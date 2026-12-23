package io.github.davidggjg.patchwork.engine

import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.classDefByOrNull
import app.morphe.patcher.patch.classDefForEach
import app.morphe.patcher.patch.document
import app.morphe.patcher.patch.listDecodableFiles
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.resourceFile
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.builder.instruction.BuilderInstruction21c
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.immutable.reference.ImmutableFieldReference
import org.w3c.dom.Element
import java.io.File
import java.util.logging.Logger

private val logger = Logger.getLogger("Identity")

private const val ICON = "android:icon"
private const val ROUND_ICON = "android:roundIcon"
private const val LABEL = "android:label"
private const val OWN_ICON = "patchwork_icon"

/** Styles of a start animation with the logo of the patches, and the one of the app closest to each. */
private val ORIGINAL_STYLES = mapOf(
    "RIVE_GLOW_MORPHE" to "RIVE_GLOW", "RIVE_GLOW_MORPHE_2" to "RIVE_GLOW",
    "MORPHE_COLOR" to "FPS_60_ONE_SECOND", "MORPHE_MONOCHROME" to "FPS_60_BLACK_AND_WHITE"
)

/**
 * The icon and the name an app has in the launcher. Patches like to put their own there. This looks at
 * what the app came with before any of them runs, and once they are through sees to it that the app
 * shows what the user chose.
 */
internal class Identity(private val choice: IconChoice, private val picture: File?, private val label: String?) {
    private class Look(val icon: String, val roundIcon: String, val label: String)

    private var application = Look("", "", "")
    private var launcher = Look("", "", "")
    private val entries = HashMap<String, Look>()
    private val iconFiles = LinkedHashMap<String, ByteArray>()
    private val colors = HashMap<String, String>()

    fun remember() {
        if (choice == IconChoice.PATCHES && label == null) return
        document("AndroidManifest.xml").use { manifest ->
            application = manifest.application().look()
            manifest.entries().forEach { entries[it.getAttribute("android:name")] = it.look() }
            val shown = manifest.entries().firstOrNull { it.isLauncher() }?.look()
            launcher = Look(
                shown?.icon.orEmpty().ifEmpty { application.icon }, shown?.roundIcon.orEmpty().ifEmpty { application.roundIcon },
                shown?.label.orEmpty().ifEmpty { application.label }
            )
        }
        if (choice == IconChoice.ORIGINAL) {
            // An icon can also be changed by overwriting the pictures it is made of
            val seen = HashSet<String>()
            (entries.values + application).flatMap { listOf(it.icon, it.roundIcon) }.forEach { keep(it, seen) }
        }
    }

    fun apply() {
        when (choice) {
            IconChoice.PATCHES -> {}
            IconChoice.ORIGINAL -> {
                val overwritten = iconFiles.count { (path, content) -> restore(path, content) } + restoreColors()
                val changed = dress { name -> entries[name] ?: launcher }
                if (overwritten + changed > 0) logger.info("The app keeps its own icon")
            }
            IconChoice.CUSTOM -> {
                val own = Look(addPicture(checkNotNull(picture?.takeIf { it.isFile }) { "The picture for the icon is gone" }), "", "")
                application = Look(own.icon, own.icon, application.label)
                dress { name -> Look(own.icon, own.icon, (entries[name] ?: launcher).label) }
            }
        }
        if (choice != IconChoice.PATCHES) keepStartAnimation()
        if (label != null) rename(label)
    }

    /** Gives the app and all its launcher entries the look [of] theirs, and tells how many had another. */
    private fun dress(of: (String) -> Look): Int = document("AndroidManifest.xml").use { manifest ->
        val app = manifest.application()
        var changed = if (app.wear(application)) 1 else 0
        manifest.entries().forEach { entry ->
            val name = entry.getAttribute("android:name")
            // An entry the patches added is one more way to start the app, or none of our business
            if ((name in entries || entry.isLauncher() || entry.hasAttribute(ICON)) && entry.wear(of(name))) changed++
        }
        changed
    }

    private fun Element.wear(look: Look): Boolean {
        val before = listOf(ICON, ROUND_ICON, LABEL).map { getAttribute(it) }
        put(ICON, look.icon)
        put(ROUND_ICON, look.roundIcon)
        put(LABEL, look.label)
        return before != listOf(look.icon, look.roundIcon, look.label)
    }

    private fun Element.put(attribute: String, value: String) = if (value.isEmpty()) removeAttribute(attribute) else setAttribute(attribute, value)

    private fun rename(label: String) = document("AndroidManifest.xml").use { manifest ->
        val app = manifest.application()
        val old = app.getAttribute(LABEL)
        app.setAttribute(LABEL, label)
        manifest.entries().forEach { entry ->
            val own = entry.getAttribute(LABEL)
            if (own.isNotEmpty() && (entry.isLauncher() || own == old)) entry.setAttribute(LABEL, label)
        }
    }

    // The files

    private fun keep(reference: String, seen: MutableSet<String>) {
        if (!reference.startsWith("@") || reference.startsWith("@android:") || !seen.add(reference)) return
        val (type, name) = reference.removePrefix("@").removePrefix("+").split('/').takeIf { it.size == 2 } ?: return
        if (type == "color") eachColor { color -> (color.getAttribute("name") == name).also { if (it) colors[name] = color.textContent } }
        val files = listDecodableFiles("res/$type*/$name.*").filter { it.substringAfterLast('/').substringBefore('.') == name }
        for (path in files) {
            val content = resourceFile(path).takeIf { it.isFile }?.readBytes() ?: continue
            iconFiles[path] = content
            if (path.endsWith(".xml")) REFERENCE.findAll(content.decodeToString()).forEach { keep(it.groupValues[1], seen) }
        }
    }

    private fun restore(path: String, content: ByteArray): Boolean {
        val file = resourceFile(path)
        if (file.isFile && file.readBytes().contentEquals(content)) return false
        file.apply { parentFile.mkdirs() }.writeBytes(content)
        return true
    }

    /** Runs [action] on every plain color of the app, and counts those it changed. */
    private fun eachColor(action: (Element) -> Boolean): Int {
        if (listDecodableFiles(COLORS).isEmpty()) return 0
        return document(COLORS).use { doc ->
            val nodes = doc.getElementsByTagName("color")
            (0 until nodes.length).map { nodes.item(it) as Element }.count(action)
        }
    }

    private fun restoreColors(): Int {
        if (colors.isEmpty()) return 0
        return eachColor { color ->
            val before = colors[color.getAttribute("name")] ?: return@eachColor false
            (before != color.textContent).also { if (it) color.textContent = before }
        }
    }

    /** Adds [picture] as an icon that launchers can cut to their own shape. */
    private fun addPicture(picture: File): String {
        picture.copyTo(resourceFile("res/drawable-nodpi/${OWN_ICON}_picture.png").apply { parentFile.mkdirs() }, overwrite = true)
        resourceFile("res/mipmap-anydpi-v26/$OWN_ICON.xml").apply { parentFile.mkdirs() }.writeText(
            """
            <?xml version="1.0" encoding="utf-8"?>
            <adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">
                <background android:drawable="@android:color/white" />
                <foreground android:drawable="@drawable/${OWN_ICON}_picture" />
            </adaptive-icon>
            """.trimIndent()
        )
        // For Android 7 and older, which know no such icons
        picture.copyTo(resourceFile("res/mipmap-xxxhdpi/$OWN_ICON.png").apply { parentFile.mkdirs() }, overwrite = true)
        return "@mipmap/$OWN_ICON"
    }

    /** The logo while an app starts is a setting of some patches, and starts out as theirs. */
    private fun keepStartAnimation() {
        val owners = mutableListOf<String>()
        classDefForEach { if (it.type.endsWith("/SplashAnimationPatch;")) owners += it.type }
        for (owner in owners) for (method in mutableClassDefBy(owner).methods) {
            if (!method.name.startsWith("getDefault")) continue
            method.implementation?.instructions?.toList().orEmpty().forEachIndexed { index, instruction ->
                if (instruction.opcode != Opcode.SGET_OBJECT) return@forEachIndexed
                val field = (instruction as ReferenceInstruction).reference as FieldReference
                val original = ORIGINAL_STYLES[field.name] ?: return@forEachIndexed
                if (classDefByOrNull(field.definingClass)?.fields?.none { it.name == original } != false) return@forEachIndexed
                method.replaceInstruction(
                    index,
                    BuilderInstruction21c(
                        Opcode.SGET_OBJECT, (instruction as OneRegisterInstruction).registerA,
                        ImmutableFieldReference(field.definingClass, original, field.type)
                    )
                )
            }
        }
    }

    private fun org.w3c.dom.Document.application() = getElementsByTagName("application").item(0) as Element

    private fun org.w3c.dom.Document.entries() = listOf("activity", "activity-alias").flatMap { tag ->
        getElementsByTagName(tag).let { nodes -> (0 until nodes.length).map { nodes.item(it) as Element } }
    }

    private fun Element.look() = Look(getAttribute(ICON), getAttribute(ROUND_ICON), getAttribute(LABEL))

    private fun Element.isLauncher(): Boolean {
        val categories = getElementsByTagName("category")
        return (0 until categories.length).any {
            (categories.item(it) as Element).getAttribute("android:name") == "android.intent.category.LAUNCHER"
        }
    }

    private companion object {
        const val COLORS = "res/values/colors.xml"
        val REFERENCE = Regex("\"(@[a-z]+/[A-Za-z0-9_.]+)\"")
    }
}
