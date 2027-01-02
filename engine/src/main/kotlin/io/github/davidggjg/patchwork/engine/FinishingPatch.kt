package io.github.davidggjg.patchwork.engine

import app.morphe.patcher.StringComparisonType
import app.morphe.patcher.extensions.InstructionExtensions.addInstruction
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.Patch
import app.morphe.patcher.patch.classDefByOrNull
import app.morphe.patcher.patch.classDefForEach
import app.morphe.patcher.patch.document
import app.morphe.patcher.patch.listDecodableFiles
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.patch.replaceStrings
import app.morphe.patcher.string
import app.morphe.patcher.util.proxy.mutableTypes.MutableClass
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.Opcodes
import com.android.tools.smali.dexlib2.builder.BuilderInstruction
import com.android.tools.smali.dexlib2.builder.instruction.BuilderInstruction35c
import com.android.tools.smali.dexlib2.builder.instruction.BuilderInstruction3rc
import com.android.tools.smali.dexlib2.dexbacked.DexBackedDexFile
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.formats.Instruction35c
import com.android.tools.smali.dexlib2.iface.instruction.formats.Instruction3rc
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.immutable.reference.ImmutableMethodReference
import org.w3c.dom.Element
import org.w3c.dom.Node
import java.io.File
import java.util.logging.Logger
import java.util.zip.ZipFile

private val logger = Logger.getLogger("Finish")

private const val GUARD = "Lio/github/davidggjg/patchwork/hook/DialogGuard;"
/** Our own code. Its dialogs are the user's, so they must never be guarded, whatever a patch did to it. */
private const val HOOK = "Lio/github/davidggjg/patchwork/hook/"
private const val DIALOG = "Landroid/app/Dialog;"
private const val BUILDER = "Landroid/app/AlertDialog\$Builder;"
private const val FRAGMENT = "Landroid/app/DialogFragment;"
private const val POPUP_WINDOW = "Landroid/widget/PopupWindow;"

/** What Android calls when something was tapped. */
private val LISTENERS = setOf(
    "onClick", "onLongClick", "onItemClick", "onItemLongClick", "onItemSelected", "onMenuItemClick",
    "onOptionsItemSelected", "onPreferenceClick", "onPreferenceTreeClick", "onPreferenceChange"
)

/**
 * Has the last word on what the patches of others made of the app: their dialogs do not open by
 * themselves, and a package they renamed carries our name rather than theirs.
 *
 * The patcher runs patches by name and finishes them the other way round. So this one goes first, when
 * it sees which classes the app came with, and is finished after all others.
 *
 * @param apk What the patches started from.
 * @param chosenNames Values the user gave to options. A package that is called so was named by the user.
 */
internal fun finishingPatch(apk: File, request: PatchRequest, guardDialogs: Boolean, chosenNames: Set<String>, identity: Identity): Patch =
    patch(name = " Patchwork finish", description = "Keeps patches from putting their own mark on the app") {
        if (guardDialogs || request.separate) dependsOn(BuiltInPatches.hook)
        val original = HashSet<String>()

        execute {
            if (guardDialogs) classDefForEach { original += it.type }
            identity.remember()
        }

        finalize {
            if (guardDialogs) guardDialogs(original, apk)
            identity.apply()
            if (request.ownPackage || request.separate) takePackage(request, chosenNames)
        }
    }

// Dialogs

private fun guardDialogs(original: Set<String>, apk: File) {
    val added = mutableListOf<String>()
    val changed = mutableListOf<String>()
    classDefForEach {
        // A patch that touches every class can make our own renderer look changed, and the original
        // APK has no hook in it to compare with. Excluding it by name is the only safe answer.
        if (it.type.startsWith(HOOK)) return@classDefForEach
        if (it.type !in original) added += it.type
        else if (it is MutableClass && it.methods.any { method -> method.opensDialogs() }) changed += it.type
    }
    var guarded = 0
    for (type in added) {
        val methods = (classDefByOrNull(type)?.methods ?: emptyList()).filter { it.implementation != null }
        if (methods.none { it.isListener() || it.opensDialogs() }) continue
        for (method in mutableClassDefBy(type).methods) {
            guarded += method.guard()
            if (method.isListener()) method.addInstruction(0, "invoke-static { }, $GUARD->tapped()V")
        }
    }
    // Some patches write a dialog right into the app. What the app itself opened there before stays as it is
    if (changed.isNotEmpty()) {
        val before = methodsWithDialogs(apk, changed.toSet())
        for (type in changed) for (method in mutableClassDefBy(type).methods) if (method.id() !in before) guarded += method.guard()
    }
    logger.info("The patches brought ${added.size} classes, which open dialogs in $guarded places")
}

private fun Method.opensDialogs() = implementation?.instructions?.any { it.guarded() != null } == true

private fun Method.id() = "$definingClass->$name${parameterTypes.joinToString("", "(", ")")}$returnType"

private fun MutableMethod.guard(): Int {
    val calls = implementation?.instructions?.toList().orEmpty().mapIndexedNotNull { index, call -> call.guarded()?.let { index to it } }
    calls.forEach { (index, call) -> replaceInstruction(index, call) }
    return calls.size
}

/** The methods of [types] that opened dialogs before anything was patched. */
private fun methodsWithDialogs(apk: File, types: Set<String>): Set<String> = ZipFile(apk).use { zip ->
    zip.entries().asSequence().filter { it.name.matches(Regex("classes\\d*\\.dex")) }.flatMapTo(HashSet()) { entry ->
        val dex = zip.getInputStream(entry).buffered().use { DexBackedDexFile.fromInputStream(Opcodes.getDefault(), it) }
        dex.classes.filter { it.type in types }.flatMap { it.methods }.filter { it.opensDialogs() }.map { it.id() }
    }
}

private fun Method.isListener() = name in LISTENERS && implementation != null

/** The call that asks [DialogGuard] instead, or null for an instruction that opens no dialog. */
private fun Instruction.guarded(): BuilderInstruction? {
    if (opcode != Opcode.INVOKE_VIRTUAL && opcode != Opcode.INVOKE_VIRTUAL_RANGE) return null
    val call = (this as ReferenceInstruction).reference as? MethodReference ?: return null
    val signature = call.name + call.parameterTypes.joinToString("", "(", ")") + call.returnType
    val owner = when (signature) {
        "show()V" -> DIALOG
        "show()Landroid/app/AlertDialog;" -> BUILDER
        "show(Landroid/app/FragmentManager;Ljava/lang/String;)V" -> FRAGMENT
        "showAtLocation(Landroid/view/View;III)V" -> POPUP_WINDOW
        else -> return null
    }
    if (!isA(call.definingClass, owner)) return null
    val guard = ImmutableMethodReference(GUARD, call.name, listOf(owner) + call.parameterTypes.map { it.toString() }, call.returnType)
    return when (this) {
        is Instruction35c -> BuilderInstruction35c(Opcode.INVOKE_STATIC, registerCount, registerC, registerD, registerE, registerF, registerG, guard)
        is Instruction3rc -> BuilderInstruction3rc(Opcode.INVOKE_STATIC_RANGE, startRegister, registerCount, guard)
        else -> null
    }
}

private fun isA(type: String, base: String): Boolean {
    var current: String? = type
    while (current != null) {
        if (current == base) return true
        // Android's own classes are not in the APK, so their names have to do
        if (current.startsWith("Landroid/")) return base == DIALOG && current.endsWith("Dialog;")
        current = classDefByOrNull(current)?.superclass
    }
    return false
}
