package io.github.davidggjg.patchwork.engine

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement

/** The one JSON dialect of the project. Lenient on reading, so older files survive newer versions. */
val PatchworkJson = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
    explicitNulls = false
    coerceInputValues = true
    classDiscriminator = "event"
}

/** Everything the engine needs for a run. It is written to a file, as a run may be another process. */
@Serializable
data class PatchRequest(
    val inputFile: String,
    val outputFile: String,
    val workDir: String,
    val packageName: String,
    val bundles: List<BundleSelection> = emptyList(),
    val popups: PopupPack? = null,
    /** Patches made for this very app by [AppReader]. */
    val made: List<MadePatch> = emptyList(),
    val appLabel: String? = null,
    val keystore: KeystoreRef,
    val device: DeviceRef,
    /** Leaves out native code and split modules this device cannot use. */
    val slim: Boolean = true,
    /** Keeps dialogs that the code of patches opens by itself from showing. */
    val guardDialogs: Boolean = true,
    /** Gives an app whose package a patch renamed a name of ours. */
    val ownPackage: Boolean = true,
    /** The name of ours. Another one is given when an app that cannot be updated already has it. */
    val ownName: String = ownPackageOf(packageName),
    /** Gives the app a name of ours whatever the patches do, so that it installs next to the original. */
    val separate: Boolean = false,
    val icon: IconChoice = IconChoice.ORIGINAL,
    /** The picture for [IconChoice.CUSTOM]: a square PNG that fills an adaptive icon, margins included. */
    val iconFile: String? = null
)

/** Whose icon, and with it whose name, a patched app shows in the launcher. */
@Serializable
enum class IconChoice {
    /** The one the app came with. */
    @SerialName("original") ORIGINAL,
    @SerialName("custom") CUSTOM,

    /** Whatever the patches make of it. */
    @SerialName("patches") PATCHES
}

@Serializable
data class BundleSelection(
    /** Names the source in the log and in failures. */
    val sourceName: String,
    val file: String,
    /** The keys of the chosen patches, as [BundleInspector] made them for the package. */
    val patches: Set<String>,
    val options: Map<String, Map<String, JsonElement>> = emptyMap()
)

@Serializable
data class KeystoreRef(val file: String, val alias: String, val password: String)

@Serializable
data class DeviceRef(
    val abis: List<String>,
    val locales: List<String> = emptyList(),
    val densityDpi: Int? = null
)

/** The stages of a run, in order. */
@Serializable
enum class Stage { LOAD, PREPARE, PATCH, BUILD, SIGN }

@Serializable
sealed interface EngineEvent {
    /** The host is alive. Until this arrives, a run can still be started some other way. */
    @Serializable @SerialName("ready")
    data class Ready(val heapMb: Long, val vm: String) : EngineEvent

    @Serializable @SerialName("log")
    data class Log(val level: String, val message: String) : EngineEvent

    @Serializable @SerialName("stage")
    data class StageStarted(val stage: Stage) : EngineEvent

    /** How far the current stage got, with [total] 0 when that is not known. */
    @Serializable @SerialName("progress")
    data class Progress(val stage: Stage, val done: Long, val total: Long, val detail: String? = null) : EngineEvent

    @Serializable @SerialName("patch")
    data class PatchFinished(val patch: String, val source: String?, val done: Int, val total: Int) : EngineEvent

    @Serializable @SerialName("memory")
    data class Memory(val usedMb: Long, val maxMb: Long) : EngineEvent

    @Serializable @SerialName("done")
    data class Done(val outputFile: String, val packageName: String, val sizeBytes: Long, val tookMs: Long) : EngineEvent

    /** @param patch The key of the patch at fault, when it was a patch, so the run can be retried without it. */
    @Serializable @SerialName("failed")
    data class Failed(
        val message: String,
        val stackTrace: String,
        val patch: String? = null,
        val source: String? = null,
        val outOfMemory: Boolean = false
    ) : EngineEvent
}

// What a bundle holds, as the app shows it

@Serializable
data class BundleInfo(
    val name: String? = null,
    val version: String? = null,
    val author: String? = null,
    val website: String? = null,
    /** The Base64 Ed25519 key the bundle is signed with, or null for an unsigned one. */
    val publicKey: String? = null,
    val patches: List<PatchInfo> = emptyList()
)

@Serializable
data class PatchInfo(
    val name: String,
    val description: String? = null,
    val category: String? = null,
    val enabled: Boolean = true,
    /** Cannot be left out. */
    val required: Boolean = false,
    /** Empty for a patch that fits any app. */
    val apps: List<AppSupport> = emptyList(),
    val options: List<OptionInfo> = emptyList()
) {
    val isUniversal get() = apps.isEmpty()

    fun fits(packageName: String) = isUniversal || apps.any { it.packageName == packageName }
}

@Serializable
data class AppSupport(
    val packageName: String,
    val name: String? = null,
    /** 0xRRGGBB. */
    val color: Int? = null,
    /** SHA-256 of the certificates the genuine app is signed with. */
    val signatures: Set<String> = emptySet(),
    /** Prefers or needs a split archive: apk, apkm, apks or xapk. */
    val fileType: String? = null,
    /** Newest first. Empty when every version is supported. */
    val versions: List<VersionSupport> = emptyList()
)

@Serializable
data class VersionSupport(
    val version: String,
    val experimental: Boolean = false,
    val minSdk: Int? = null,
    val note: String? = null
)

@Serializable
data class OptionInfo(
    val key: String,
    val title: String? = null,
    val description: String? = null,
    val required: Boolean = false,
    val kind: OptionKind,
    val default: JsonElement? = null,
    /** Suggested values by the label to show for them. */
    val presets: Map<String, JsonElement> = emptyMap(),
    val min: Double? = null,
    val max: Double? = null,
    val step: Double? = null
)

@Serializable
enum class OptionKind { TEXT, BOOLEAN, INTEGER, DECIMAL, COLOR, LIST, IMAGE, FILE, FOLDER }
