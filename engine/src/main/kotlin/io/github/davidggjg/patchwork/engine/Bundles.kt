package io.github.davidggjg.patchwork.engine

import app.morphe.patcher.patch.ApkArchitecture
import app.morphe.patcher.patch.ColorOption
import app.morphe.patcher.patch.FilePathOption
import app.morphe.patcher.patch.FloatSliderOption
import app.morphe.patcher.patch.FolderOption
import app.morphe.patcher.patch.ImageOption
import app.morphe.patcher.patch.InstallerType
import app.morphe.patcher.patch.IntSliderOption
import app.morphe.patcher.patch.Option
import app.morphe.patcher.patch.Patch
import app.morphe.patcher.patch.PatchAvailability
import app.morphe.patcher.patch.PatchBundleSignature
import app.morphe.patcher.patch.coerceOptionValue
import app.morphe.patcher.patch.loadPatchesFromDex
import app.morphe.patcher.patch.loadPatchesFromJar
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import java.io.File
import java.util.jar.JarFile
import java.util.logging.Logger

private val logger = Logger.getLogger("Bundles")

/** Android runs dex, everything else class files, and a bundle carries both. */
internal val isAndroid = System.getProperty("java.vm.name") == "Dalvik"

internal fun loadPatches(bundle: File): List<Patch> {
    // Android 14 and later refuse to load dex from a file that can still be written
    bundle.setReadOnly()
    val loaded = if (isAndroid) loadPatchesFromDex(setOf(bundle)) else loadPatchesFromJar(setOf(bundle))
    return loaded.filter { !it.name.isNullOrBlank() }.sortedBy { it.name }
}

/**
 * The patches of a bundle that fit [packageName], by the key a selection names them with. Two patches
 * may share a name, and the later ones are told apart by a number, always in the same order.
 */
internal fun List<Patch>.keyedFor(packageName: String): Map<String, Patch> {
    val keyed = LinkedHashMap<String, Patch>()
    filter { patch -> patch.packages().let { it.isEmpty() || packageName in it } }
        .sortedWith(compareBy({ it.name }, { it.packages().isEmpty() }, { it.packages().sorted().joinToString() }))
        .forEach { patch ->
            val name = patch.name!!
            val key = generateSequence(1) { it + 1 }.map { if (it == 1) name else "$name ($it)" }.first { it !in keyed }
            keyed[key] = patch
        }
    return keyed
}

private fun Patch.packages(): Set<String> =
    compatibility?.map { it.packageName ?: return emptySet() }?.toSet().orEmpty()

/** Reads what a bundle holds without patching anything. */
object BundleInspector {
    /**
     * @throws SecurityException If the bundle is signed and was changed since.
     */
    fun inspect(file: File): BundleInfo {
        val publicKey = PatchBundleSignature.verify(file)
        val manifest = runCatching { JarFile(file).use { it.manifest?.mainAttributes } }.getOrNull()
        return BundleInfo(
            name = manifest?.getValue("Name"),
            version = manifest?.getValue("Version"),
            author = manifest?.getValue("Author"),
            website = manifest?.getValue("Website")?.takeIf { it.startsWith("https://") },
            publicKey = publicKey,
            patches = loadPatches(file).map { it.toInfo() }
        )
    }

    /** The keys of [patches] for [packageName], matching what the engine resolves a selection with. */
    fun keyed(patches: List<PatchInfo>, packageName: String): Map<String, PatchInfo> {
        val keyed = LinkedHashMap<String, PatchInfo>()
        patches.filter { it.fits(packageName) }
            .sortedWith(
                compareBy(
                    { it.name },
                    { it.isUniversal },
                    { patch -> patch.apps.map { it.packageName }.distinct().sorted().joinToString() }
                )
            )
            .forEach { patch ->
                val key = generateSequence(1) { it + 1 }
                    .map { if (it == 1) patch.name else "${patch.name} ($it)" }
                    .first { it !in keyed }
                keyed[key] = patch
            }
        return keyed
    }

    private fun Patch.toInfo(): PatchInfo {
        // Asked once for the way this app installs. A resolver is code of the bundle, so it may fail
        val state = availability?.let { resolver ->
            runCatching { resolver.resolve(InstallerType.STANDARD, ApkArchitecture.ARM64_V8A) }.getOrNull()
        }
        return PatchInfo(
            name = name!!,
            description = description?.trim()?.ifEmpty { null },
            category = category,
            enabled = when (state) {
                PatchAvailability.ENABLED, PatchAvailability.REQUIRED -> true
                PatchAvailability.DISABLED, PatchAvailability.UNAVAILABLE -> false
                null -> default
            },
            required = state == PatchAvailability.REQUIRED,
            apps = if (packages().isEmpty()) emptyList() else compatibility.orEmpty().map { app ->
                AppSupport(
                    packageName = app.packageName!!,
                    name = app.name,
                    color = app.appIconColor,
                    signatures = app.signatures.orEmpty().mapTo(LinkedHashSet()) { it.lowercase() },
                    fileType = app.apkFileType?.name?.substringBefore('_')?.lowercase(),
                    versions = if (app.targets.any { it.version == null && !it.isExperimental }) emptyList()
                    else app.targets.filter { it.version != null }.sortedDescending().map {
                        VersionSupport(it.version!!, it.isExperimental, it.minSdk, it.description)
                    }
                )
            },
            options = options.values.map { it.toInfo() }
        )
    }

    private fun Option<*>.toInfo() = OptionInfo(
        key = key,
        title = title,
        description = description,
        required = required,
        kind = when (this) {
            is ColorOption -> OptionKind.COLOR
            is ImageOption -> OptionKind.IMAGE
            is FolderOption -> OptionKind.FOLDER
            is FilePathOption -> OptionKind.FILE
            else -> when (type.classifier) {
                Boolean::class -> OptionKind.BOOLEAN
                Int::class, Long::class -> OptionKind.INTEGER
                Float::class, Double::class -> OptionKind.DECIMAL
                List::class -> OptionKind.LIST
                else -> OptionKind.TEXT
            }
        },
        default = default?.toJson(),
        presets = values.orEmpty().mapValues { (_, value) -> value.toJson() }.filterValues { it !is JsonNull },
        min = (this as? IntSliderOption)?.min?.toDouble() ?: (this as? FloatSliderOption)?.min?.toDouble(),
        max = (this as? IntSliderOption)?.max?.toDouble() ?: (this as? FloatSliderOption)?.max?.toDouble(),
        step = (this as? IntSliderOption)?.step?.toDouble() ?: (this as? FloatSliderOption)?.step?.toDouble()
    )
}

/** Hands [values] to the patch, skipping what it does not know or does not take. */
internal fun Patch.applyOptions(values: Map<String, JsonElement>) = values.forEach { (key, json) ->
    val value = json.toValue() ?: return@forEach
    if (key !in options) return@forEach logger.warning("\"$name\" has no option \"$key\"")
    try {
        options[key] = coerceOptionValue(options[key].type, value)
            ?: return@forEach logger.warning("\"$name\" does not take \"$value\" for \"$key\"")
    } catch (e: Exception) {
        throw IllegalArgumentException("Option \"$key\" of \"$name\" does not accept \"$value\"", e)
    }
}

private fun Any?.toJson(): JsonElement = when (this) {
    null -> JsonNull
    is Boolean -> JsonPrimitive(this)
    is Number -> JsonPrimitive(this)
    is Iterable<*> -> JsonArray(map { it.toJson() })
    is Array<*> -> JsonArray(map { it.toJson() })
    else -> JsonPrimitive(toString())
}

private fun JsonElement.toValue(): Any? = when (this) {
    is JsonNull -> null
    is JsonPrimitive -> if (isString) content else booleanOrNull ?: longOrNull ?: doubleOrNull ?: content
    is JsonArray -> map { it.toValue() }
    is JsonObject -> toString()
}
