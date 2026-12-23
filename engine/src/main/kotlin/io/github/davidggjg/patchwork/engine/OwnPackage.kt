package io.github.davidggjg.patchwork.engine

import app.morphe.patcher.StringComparisonType
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.classDefByOrNull
import app.morphe.patcher.patch.classDefForEach
import app.morphe.patcher.patch.document
import app.morphe.patcher.patch.listDecodableFiles
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.replaceStrings
import app.morphe.patcher.string
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.builder.BuilderInstruction
import com.android.tools.smali.dexlib2.builder.instruction.BuilderInstruction35c
import com.android.tools.smali.dexlib2.builder.instruction.BuilderInstruction3rc
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.formats.Instruction35c
import com.android.tools.smali.dexlib2.iface.instruction.formats.Instruction3rc
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.immutable.reference.ImmutableMethodReference
import org.w3c.dom.Element
import org.w3c.dom.Node
import java.util.logging.Logger

private val logger = Logger.getLogger("Package")

private const val RESOURCE_NAMES = "Lio/github/davidggjg/patchwork/hook/ResourceNames;"
private const val RESOURCES = "Landroid/content/res/Resources;"

/** Attributes of the manifest that name a class, which a manifest may shorten by its package. */
private val CLASS_ATTRIBUTES = listOf(
    "android:name", "android:targetActivity", "android:parentActivityName", "android:backupAgent",
    "android:manageSpaceActivity", "android:appComponentFactory", "android:zygotePreloadName"
)
private val COMPONENTS = listOf("application", "activity", "activity-alias", "service", "receiver", "provider")

/**
 * The name of an app that sits next to the original.
 *
 * @param attempt Counts up when an app has the name that was signed by someone else.
 */
fun ownPackageOf(packageName: String, attempt: Int = 1) = "patchwork${if (attempt == 1) "" else attempt.toString()}.$packageName"

internal fun takePackage(request: PatchRequest, chosenNames: Set<String>) {
    val theirs = document("AndroidManifest.xml").use { it.documentElement.getAttribute("package") }
    if (theirs in chosenNames) return
    if (theirs == request.packageName) {
        if (request.separate) moveAside(request.packageName, request.ownName)
        return
    }
    val rename = Renaming(theirs, request.ownName, request.packageName) { classDefByOrNull("L${it.replace('.', '/')};") != null }
    val files = listOf("AndroidManifest.xml", "res/values/strings.xml") + listDecodableFiles("res/xml")
    for (file in files.distinct()) document(file).use { rename(it.documentElement) }
    replaceStrings(listOf(string(theirs, StringComparisonType.CONTAINS))) { _, _, text -> rename(text) }
    logger.info("The patches named the package $theirs, it is ${request.ownName} now")
}

/**
 * Gives an app that no patch renamed the name [ours]. Android installs it next to the original then,
 * as long as the two share none of the names there can only be one of on a device.
 */
private fun moveAside(original: String, ours: String) {
    val prefix = ours.removeSuffix(original)
    val names = LinkedHashSet<String>()
    val fromResources = HashSet<String>()

    document("AndroidManifest.xml").use { manifest ->
        val root = manifest.documentElement
        for (tag in COMPONENTS) root.each(tag) { it.spellOutClasses(original) }
        // The original keeps the names, whichever of the two comes first
        root.each("provider") { provider ->
            provider.getAttribute("android:authorities").split(';').filter { it.isNotBlank() }.forEach {
                if (it.startsWith("@string/")) fromResources += it.removePrefix("@string/") else names += it.trim()
            }
        }
        for (tag in listOf("permission", "permission-tree", "permission-group")) root.each(tag) { names += it.getAttribute("android:name") }
        // Shared with apps of the same signature, which ours no longer has
        root.removeAttribute("android:sharedUserId")
        root.removeAttribute("android:sharedUserLabel")
        root.setAttribute("package", ours)
    }
    if (fromResources.isNotEmpty()) document("res/values/strings.xml").use { strings ->
        strings.documentElement.each("string") { if (it.getAttribute("name") in fromResources) names += it.textContent.trim() }
    }

    val aside = MovingAside(original, prefix, names - "")
    val files = listOf("AndroidManifest.xml", "res/values/strings.xml") + listDecodableFiles("res/xml")
    for (file in files.distinct()) document(file).use { it.documentElement.rewrite(aside::invoke) }
    replaceStrings((names + original).map { string(it, StringComparisonType.CONTAINS) }) { _, _, text -> aside(text) }
    findResourcesByOldName()
    logger.info("The app is named $ours and installs next to the original")
}

private fun Element.each(tag: String, action: (Element) -> Unit) {
    val nodes = getElementsByTagName(tag)
    (0 until nodes.length).map { nodes.item(it) as Element }.forEach(action)
}

private fun Element.spellOutClasses(packageName: String) = CLASS_ATTRIBUTES.forEach { attribute ->
    val name = getAttribute(attribute)
    if (name.startsWith(".")) setAttribute(attribute, packageName + name)
    else if (name.isNotEmpty() && '.' !in name) setAttribute(attribute, "$packageName.$name")
}

/**
 * The resources of an app stay filed under its old name. Code that looks one up by the name of the
 * running app would find nothing, so it goes through [RESOURCE_NAMES], which knows both.
 */
private fun findResourcesByOldName() {
    val callers = mutableListOf<String>()
    classDefForEach { type ->
        if (type.type != RESOURCE_NAMES && type.methods.any { method -> method.implementation?.instructions?.any { it.looksUpResource() } == true }) callers += type.type
    }
    for (type in callers) for (method in mutableClassDefBy(type).methods) {
        val calls = method.implementation?.instructions?.toList().orEmpty().withIndex().filter { (_, call) -> call.looksUpResource() }
        for ((index, call) in calls) call.throughResourceNames()?.let { method.replaceInstruction(index, it) }
    }
}

private fun Instruction.looksUpResource(): Boolean {
    if (opcode != Opcode.INVOKE_VIRTUAL && opcode != Opcode.INVOKE_VIRTUAL_RANGE) return false
    val call = (this as ReferenceInstruction).reference as? MethodReference ?: return false
    return call.name == "getIdentifier" && call.definingClass == RESOURCES
}

private fun Instruction.throughResourceNames(): BuilderInstruction? {
    val text = "Ljava/lang/String;"
    val lookup = ImmutableMethodReference(RESOURCE_NAMES, "getIdentifier", listOf(RESOURCES, text, text, text), "I")
    return when (this) {
        is Instruction35c -> BuilderInstruction35c(Opcode.INVOKE_STATIC, registerCount, registerC, registerD, registerE, registerF, registerG, lookup)
        is Instruction3rc -> BuilderInstruction3rc(Opcode.INVOKE_STATIC_RANGE, startRegister, registerCount, lookup)
        else -> null
    }
}

/** Puts [prefix] before [names] wherever they stand, and before the package [original] where it stands alone. */
internal class MovingAside(private val original: String, private val prefix: String, names: Set<String>) {
    // "app.files" is in neither "my.app.files" nor "app.files.more"
    private val pattern = names.takeIf { it.isNotEmpty() }?.sortedByDescending { it.length }
        ?.joinToString("|", "(?<![A-Za-z0-9_.])(?:", ")(?!\\.?[A-Za-z0-9_])") { Regex.escape(it) }?.toRegex()

    operator fun invoke(text: String): String {
        // The name is also how the classes of the app start, and those stay where they are
        if (text == original || text == "package:$original") return text.replace(original, prefix + original)
        return pattern?.replace(text) { prefix + it.value } ?: text
    }
}

/** Changes the attributes and texts below this node. */
private fun Node.rewrite(change: (String) -> String) {
    if (this is Element) for (i in 0 until attributes.length) {
        val attribute = attributes.item(i)
        val changed = change(attribute.nodeValue)
        if (changed != attribute.nodeValue) attribute.nodeValue = changed
    } else if (nodeType == Node.TEXT_NODE) {
        val changed = change(nodeValue)
        if (changed != nodeValue) nodeValue = changed
    }
    for (i in 0 until childNodes.length) childNodes.item(i).rewrite(change)
}

/** Replaces the package [theirs], and what is named after it, such as authorities and permissions. */
internal class Renaming(
    private val theirs: String, private val ours: String, private val original: String, private val isClass: (String) -> Boolean
) {
    // "app.other" is in neither "my.app.other" nor "app.others"
    private val pattern = Regex("(?<![A-Za-z0-9_.])${Regex.escape(theirs)}(?![A-Za-z0-9])")

    operator fun invoke(text: String): String {
        if (theirs !in text || isClass(text)) return text
        return pattern.replace(text) { match ->
            // The name of the original may start with theirs
            if (original.length > theirs.length && text.startsWith(original, match.range.first)) match.value else ours
        }
    }

    operator fun invoke(node: Node) = node.rewrite { this(it) }
}
