package io.github.davidggjg.patchwork.engine

import com.android.tools.smali.dexlib2.Opcodes
import com.android.tools.smali.dexlib2.dexbacked.DexBackedDexFile
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.reandroid.arsc.chunk.xml.AndroidManifestBlock
import com.reandroid.arsc.chunk.xml.ResXmlElement
import java.io.File
import java.io.InputStream
import java.nio.ByteBuffer
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream

/**
 * Reads an app from its manifest to the last of its methods and makes patches out of what is there.
 * Nothing is looked up anywhere, so it works on an app nobody ever made a patch for.
 */
class AppReader(private val file: File, private val packageName: String, private val versionCode: Long) {
    private val own = OwnCode(packageName)
    private var classes = 0
    private var methods = 0
    private var screens = 0
    private val builtWith = LinkedHashSet<String>()
    private val seen = LinkedHashSet<Sdk>()
    private val found = LinkedHashMap<String, Tally>()
    private var targetSdk = 0

    private class Tally(val patch: MadePatch) {
        var places = 0
        val examples = LinkedHashSet<String>()
    }

    /** @param progress How much of the code was read, from 0 to 1, and how many classes that were. */
    fun read(progress: (Float, Int) -> Unit = { _, _ -> }): AppReport {
        ZipFile(file).use { zip ->
            val entries = zip.entries().asSequence().toList()
            val modules = entries.filter { it.name.endsWith(".apk", true) }
            if (modules.isEmpty() || entries.any { it.name == MANIFEST }) {
                val total = entries.filter { it.name.isDex() }.sumOf { it.size }.coerceAtLeast(1)
                var done = 0L
                // The manifest first, as some of what the code is worth depends on it
                for (entry in entries.sortedBy { it.name != MANIFEST }) {
                    take(entry.name) { zip.getInputStream(entry).use { it.readBytes() } }
                    if (entry.name.isDex()) {
                        done += entry.size
                        progress(done.toFloat() / total, classes)
                    }
                }
            } else {
                val total = modules.sumOf { it.size }.coerceAtLeast(1)
                var done = 0L
                for (module in modules) {
                    ZipInputStream(zip.getInputStream(module).buffered()).use { inner ->
                        generateSequence { inner.nextEntry }.forEach { entry ->
                            take(entry.name) { inner.readBytes() }
                            if (entry.name.isDex()) progress(done.toFloat() / total, classes)
                        }
                    }
                    done += module.size
                    progress(done.toFloat() / total, classes)
                }
            }
        }
        return report()
    }

    private fun take(name: String, bytes: () -> ByteArray) {
        when {
            name == MANIFEST -> manifest(bytes().inputStream())
            name.isDex() -> DexBackedDexFile(Opcodes.getDefault(), ByteBuffer.wrap(bytes())).classes.forEach(::take)
            else -> FRAMEWORKS.firstOrNull { it.second.containsMatchIn(name) }?.let { builtWith += it.first }
        }
    }

    // The manifest

    private fun manifest(input: InputStream) {
        val root = AndroidManifestBlock.load(input).manifestElement ?: return
        val permissions = root.children("uses-permission", "uses-permission-sdk-23").mapNotNullTo(HashSet()) { it.text(NAME) }
        targetSdk = maxOf(targetSdk, root.children("uses-sdk").firstNotNullOfOrNull { it.number(TARGET_SDK) } ?: 0)
        PermissionGroup.entries.forEach { group ->
            val asked = group.names.intersect(permissions)
            // Older apps never ask, and take for granted what they declared
            if (asked.isNotEmpty() && (targetSdk >= 23 || group == PermissionGroup.AD_ID)) {
                add(MadePatch(MadeKind.PERMISSION, group.name), asked.map { it.substringAfterLast('.') })
            }
        }

        val application = root.children("application").firstOrNull() ?: return
        val activities = application.children("activity").toList()
        screens += activities.size
        activities.filter { it.number(ORIENTATION) in PORTRAIT }.let { fixed ->
            if (fixed.isNotEmpty()) add(MadePatch(MadeKind.ROTATION), fixed.names())
        }
        val rigid = (listOf(application) + activities).filter { it.number(RESIZEABLE) == 0 }
        if (rigid.isNotEmpty()) add(MadePatch(MadeKind.SPLIT_SCREEN), rigid.names())
        val starters = application.children("receiver").filter { receiver ->
            receiver.children("intent-filter").flatMap { it.children("action") }.any { it.text(NAME) in BOOT_ACTIONS }
        }.toList()
        if (starters.isNotEmpty()) add(MadePatch(MadeKind.BOOT), starters.names())
    }

    private fun List<ResXmlElement>.names() = mapNotNull { it.text(NAME)?.substringAfterLast('.') }

    // The code

    private fun take(type: ClassDef) {
        classes++
        val name = type.type
        val ad = Sdks.ads.firstOrNull { it.owns(name) }
        val tracker = Sdks.trackers.firstOrNull { it.owns(name) }
        if (ad != null) seen += ad
        if (tracker != null && seen.add(tracker) && tracker.flags.isNotEmpty()) add(tracker.patch(MadeKind.TRACKER), emptyList(), 0)
        val isOwn = name in own
        for (method in type.methods) {
            methods++
            if (ad?.isEntrance(method) == true) add(ad.patch(MadeKind.ADS), listOf(method.place()))
            if (tracker?.isEntrance(method) == true) add(tracker.patch(MadeKind.TRACKER), listOf(method.place()))
            if (isOwn) {
                method.nag()?.let { add(MadePatch(MadeKind.NAG, it.name), listOf(method.place())) }
                method.switches().forEach { site ->
                    add(MadePatch(MadeKind.SWITCH, site.id.toString(), site.id.title, turnOn = !site.default), listOf(method.place()))
                }
            }
            if ((isOwn || ad == null && tracker == null) && method.secures()) add(MadePatch(MadeKind.SCREENSHOTS), listOf(method.place()))
        }
    }

    private fun Sdk.patch(kind: MadeKind) = MadePatch(kind, title, title)

    private fun Method.place() =
        definingClass.removeSurrounding("L", ";").substringAfterLast('/') + "." + name

    private fun add(patch: MadePatch, examples: Collection<String>, places: Int = examples.size) {
        val tally = found.getOrPut(patch.key) { Tally(patch) }
        tally.places += places
        examples.forEach { if (tally.examples.size < EXAMPLES) tally.examples += it }
    }

    private fun report(): AppReport {
        val patches = found.values.map { it.patch.copy(places = it.places, examples = it.examples.toList()) }
        // Of hundreds of questions, the ones asked most say the most about the app
        val (switches, rest) = patches.partition { it.kind == MadeKind.SWITCH }
        val chosen = switches.groupBy { SwitchId.of(it.target).origin }
            .flatMap { (_, list) -> list.sortedByDescending { it.places }.take(SWITCHES) }
        val reached = rest.filter { it.kind == MadeKind.ADS || it.kind == MadeKind.TRACKER }.mapTo(HashSet()) { it.target }
        return AppReport(
            packageName = packageName, versionCode = versionCode, classes = classes, methods = methods, screens = screens,
            builtWith = builtWith.toList(), beyondReach = seen.map { it.title }.filter { it !in reached },
            patches = rest.sortedBy { it.kind.ordinal } + chosen.sortedWith(compareBy({ SwitchId.of(it.target).origin }, { it.title }))
        )
    }

    private fun ResXmlElement.children(vararg names: String) = elements.asSequence().filter { it.name in names }
    private fun ResXmlElement.text(id: Int) = searchAttributeByResourceId(id)?.valueString
    private fun ResXmlElement.number(id: Int) = searchAttributeByResourceId(id)?.data

    private companion object {
        const val MANIFEST = "AndroidManifest.xml"
        const val EXAMPLES = 5
        const val SWITCHES = 30
        const val NAME = 0x01010003
        const val TARGET_SDK = 0x01010270
        const val ORIENTATION = 0x0101001e
        const val RESIZEABLE = 0x010104f6

        /** What Android calls portrait, its sensor, reverse and user kinds. */
        val PORTRAIT = setOf(1, 7, 9, 12)
        val FRAMEWORKS = listOf(
            "Flutter" to Regex("^lib/.*/libflutter\\.so$"), "Unity" to Regex("^lib/.*/libunity\\.so$"),
            "React Native" to Regex("^lib/.*/libreactnative(jni)?\\.so$|^assets/index\\.android\\.bundle$"),
            "Cordova" to Regex("^assets/www/cordova\\.js$"), ".NET" to Regex("^lib/.*/libmono(droid|sgen.*)\\.so$"),
            "Unreal" to Regex("^lib/.*/libUE4\\.so$|^lib/.*/libUnreal\\.so$"), "Godot" to Regex("^lib/.*/libgodot_android\\.so$")
        )
    }
}

internal val BOOT_ACTIONS = setOf(
    "android.intent.action.BOOT_COMPLETED", "android.intent.action.LOCKED_BOOT_COMPLETED",
    "android.intent.action.QUICKBOOT_POWERON", "com.htc.intent.action.QUICKBOOT_POWERON"
)

private fun String.isDex() = DEX.matches(this)
private val DEX = Regex("classes\\d*\\.dex")
