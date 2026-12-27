package io.github.davidggjg.patchwork.engine

import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.Patch
import app.morphe.patcher.patch.classDefForEach
import app.morphe.patcher.patch.document
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.builder.BuilderInstruction
import com.android.tools.smali.dexlib2.builder.instruction.BuilderInstruction35c
import com.android.tools.smali.dexlib2.builder.instruction.BuilderInstruction3rc
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.formats.Instruction35c
import com.android.tools.smali.dexlib2.iface.instruction.formats.Instruction3rc
import com.android.tools.smali.dexlib2.immutable.reference.ImmutableMethodReference
import org.w3c.dom.Document
import org.w3c.dom.Element
import java.util.logging.Logger

private val logger = Logger.getLogger("Made")

private const val SCREENS = "Lio/github/davidggjg/patchwork/hook/ScreenGuard;"

/** Does to an app what [AppReader] found that can be done. */
internal object MadePatches {
    fun of(chosen: List<MadePatch>, packageName: String): List<Pair<MadePatch, Patch>> {
        val places = Places(chosen, OwnCode(packageName))
        return chosen.map { it to patchFor(it, places) }
    }

    private fun patchFor(made: MadePatch, places: Places): Patch = patch(name = "Made ${made.key}", description = made.title) {
        if (made.kind == MadeKind.SCREENSHOTS) dependsOn(BuiltInPatches.hook)
        execute {
            val changed = when (made.kind) {
                MadeKind.ADS, MadeKind.TRACKER -> {
                    val sdk = checkNotNull(Sdks.of(made)) { "${made.target} is unknown" }
                    if (sdk.flags.isNotEmpty()) document("AndroidManifest.xml").use { it.declare(sdk.flags) }
                    places.change(made) { if (sdk.isEntrance(it)) it.silence() else 0 } + sdk.flags.size
                }
                MadeKind.NAG -> places.change(made) { if (it.nag()?.name == made.target) it.silence() else 0 }
                MadeKind.SWITCH -> places.change(made) { it.flip(SwitchId.of(made.target), made.turnOn) }
                MadeKind.SCREENSHOTS -> places.change(made) { if (it.secures()) it.reveal() else 0 }
                MadeKind.PERMISSION -> document("AndroidManifest.xml").use { it.withoutPermissions(PermissionGroup.valueOf(made.target).names) }
                MadeKind.ROTATION -> document("AndroidManifest.xml").use { it.rotate() }
                MadeKind.SPLIT_SCREEN -> document("AndroidManifest.xml").use { it.resize() }
                MadeKind.BOOT -> document("AndroidManifest.xml").use { it.withoutBoot() }
            }
            // Better no app than one that only claims to be changed
            check(changed > 0) { "The app has nothing like it any more" }
            logger.info("${made.key}: $changed places")
        }
    }

    /** Which classes each patch is about. All of the code is gone through once, however many patches there are. */
    private class Places(private val chosen: List<MadePatch>, private val own: OwnCode) {
        private var types: Map<String, Set<String>>? = null

        fun change(made: MadePatch, change: (MutableMethod) -> Int): Int {
            val all = types ?: find().also { types = it }
            return all[made.key].orEmpty().sumOf { type -> mutableClassDefBy(type).methods.sumOf(change) }
        }

        private fun find(): Map<String, Set<String>> {
            val found = HashMap<String, MutableSet<String>>()
            val sdks = chosen.filter { it.kind == MadeKind.ADS || it.kind == MadeKind.TRACKER }.mapNotNull { made -> Sdks.of(made)?.let { made.key to it } }
            val nags = chosen.filter { it.kind == MadeKind.NAG }.associateBy { it.target }
            val switches = chosen.filter { it.kind == MadeKind.SWITCH }.associateBy { it.target }
            val secure = chosen.firstOrNull { it.kind == MadeKind.SCREENSHOTS }
            classDefForEach { type ->
                fun note(key: String) = found.getOrPut(key) { LinkedHashSet() }.add(type.type)
                val sdk = sdks.firstOrNull { it.second.owns(type.type) }
                val isOwn = (nags.isNotEmpty() || switches.isNotEmpty()) && type.type in own
                for (method in type.methods) {
                    if (sdk != null && sdk.second.isEntrance(method)) note(sdk.first)
                    if (isOwn && nags.isNotEmpty()) method.nag()?.let { nags[it.name] }?.let { note(it.key) }
                    if (isOwn && switches.isNotEmpty()) method.switches().forEach { site -> switches[site.id.toString()]?.let { note(it.key) } }
                    if (secure != null && Sdks.ads.none { it.owns(type.type) } && method.secures()) note(secure.key)
                }
            }
            return found
        }
    }

    // Code

    /** Lets the method return before it did anything, and say no where it has to say something. */
    private fun MutableMethod.silence(): Int {
        if (returnType == "V") addInstruction(0, "return-void")
        // A method without a register of its own has none to answer with
        else if (implementation!!.registerCount > 0) addInstructions(0, "const/4 v0, 0x0\nreturn v0")
        else return 0
        return 1
    }

    private fun MutableMethod.flip(id: SwitchId, on: Boolean): Int {
        val sites = switches().filter { it.id == id }
        val answer = if (on) "0x1" else "0x0"
        for (site in sites) {
            if (site.result == null) replaceInstruction(0, "const/16 v${register(0)}, $answer")
            // The question is still asked, and the answer is another
            else replaceInstruction(site.result, "const/16 v${register(site.result)}, $answer")
        }
        return sites.size
    }

    private fun MutableMethod.register(index: Int) = (implementation!!.instructions.elementAt(index) as OneRegisterInstruction).registerA

    /** Has [SCREENS] make the calls, which leaves the one flag out. */
    private fun MutableMethod.reveal(): Int {
        val calls = implementation!!.instructions.toList().mapIndexedNotNull { index, call -> call.unsecured()?.let { index to it } }
        calls.forEach { (index, call) -> replaceInstruction(index, call) }
        return calls.size
    }

    private fun Instruction.unsecured(): BuilderInstruction? = secures()?.let { call ->
        val guard = ImmutableMethodReference(SCREENS, call.name, listOf(call.definingClass) + call.parameterTypes.map { it.toString() }, "V")
        when (this) {
            is Instruction35c -> BuilderInstruction35c(Opcode.INVOKE_STATIC, registerCount, registerC, registerD, registerE, registerF, registerG, guard)
            is Instruction3rc -> BuilderInstruction3rc(Opcode.INVOKE_STATIC_RANGE, startRegister, registerCount, guard)
            else -> null
        }
    }

    // Manifest

    private fun Document.all(vararg tags: String) = tags.flatMap { tag -> getElementsByTagName(tag).let { list -> List(list.length) { list.item(it) as Element } } }

    private fun Element.drop() = parentNode.removeChild(this)

    private fun Document.declare(flags: Map<String, String>) {
        val application = all("application").first()
        for ((name, value) in flags) {
            val entry = all("meta-data").firstOrNull { it.parentNode === application && it.getAttribute("android:name") == name }
                ?: createElement("meta-data").also { it.setAttribute("android:name", name); application.appendChild(it) }
            entry.removeAttribute("android:resource")
            entry.setAttribute("android:value", value)
        }
    }

    private fun Document.withoutPermissions(names: Set<String>) =
        all("uses-permission", "uses-permission-sdk-23").filter { it.getAttribute("android:name") in names }.onEach { it.drop() }.size

    private fun Document.rotate() = all("activity").filter { it.getAttribute("android:screenOrientation") in PORTRAIT }
        .onEach { it.removeAttribute("android:screenOrientation") }.size

    private fun Document.resize() = all("application", "activity").filter { it.getAttribute("android:resizeableActivity") == "false" }
        .onEach { it.setAttribute("android:resizeableActivity", "true") }.size

    private fun Document.withoutBoot() = all("receiver").flatMap { receiver -> all("action").filter { it.isWithin(receiver) } }
        .filter { it.getAttribute("android:name") in BOOT_ACTIONS }.onEach { action ->
            val filter = action.parentNode as Element
            action.drop()
            // A filter without an action is no filter
            if (filter.getElementsByTagName("action").length == 0) filter.drop()
        }.size

    private fun Element.isWithin(other: Element) = generateSequence(parentNode) { it.parentNode }.any { it === other }

    private val PORTRAIT = setOf("portrait", "sensorPortrait", "reversePortrait", "userPortrait")
}
