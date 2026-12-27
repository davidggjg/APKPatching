package io.github.davidggjg.patchwork.data

import io.github.davidggjg.patchwork.engine.IconChoice
import io.github.davidggjg.patchwork.engine.BundleInfo
import io.github.davidggjg.patchwork.engine.Popup
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement

// What is kept on disk, each in a JSON file of its own. Fields are only ever added, with a default.

@Serializable
enum class ThemeMode { SYSTEM, LIGHT, DARK }

@Serializable
data class Settings(
    val onboarded: Boolean = false,
    val theme: ThemeMode = ThemeMode.SYSTEM,
    /** Colors from the wallpaper instead of our own. */
    val wallpaperColors: Boolean = false,
    /** Leaves out native code and split modules of other devices. */
    val slimApks: Boolean = true,
    /** Keeps dialogs that patches open by themselves from showing, so the only popups are the user's. */
    val onlyOwnPopups: Boolean = true,
    /** Gives an app a name of ours where a patch would give it the package name of its maker. */
    val ownPackages: Boolean = true,
    /** Keeps the original APKs, so patching again needs no download. */
    val keepOriginals: Boolean = true,
    /** Heap of the engine process in MB, 0 to choose by the memory of the device. */
    val engineHeapMb: Int = 0,
    val backgroundUpdates: Boolean = true,
    /** The site the browser opens first when an APK is missing. */
    val apkSite: ApkSite = ApkSite.APKMIRROR,
    val keyBackedUp: Boolean = false,
    /** The version of this app the user chose not to update to. */
    val skippedUpdate: Int = 0
)

@Serializable
enum class ApkSite(val label: String) {
    APKMIRROR("APKMirror"),
    APKPURE("APKPure"),
    UPTODOWN("Uptodown"),
    GOOGLE("Google")
}

/** A place patches come from. */
@Serializable
data class Source(
    val id: String,
    /** A repository, or the address of a bundle or of the JSON that describes one. */
    val url: String,
    val name: String,
    val owner: String = "",
    val icon: String? = null,
    val official: Boolean = false,
    val enabled: Boolean = true,
    val prerelease: Boolean = false,
    /** The version on disk, or null before the first download. */
    val version: String? = null,
    val changelog: String? = null,
    val updatedAt: Long = 0,
    /** The key the first signed bundle came with. Every later one has to be signed with it too. */
    val publicKey: String? = null
)

/** A [Source] along with what its bundle holds. */
data class LoadedSource(
    val source: Source,
    val info: BundleInfo? = null,
    val busy: Boolean = false,
    val error: String? = null
) {
    val isUsable get() = source.enabled && info != null

    /** The version to show. A bundle added by its own address only has one inside. */
    val version get() = info?.version?.removePrefix("v") ?: source.version.orEmpty()
}

/** What the user chose for one app. Only what differs from the defaults of a source is kept. */
@Serializable
data class AppSetup(
    /** The sources used for the app, or null for the recommended one. */
    val sources: Set<String>? = null,
    /** By source and patch, whether it is on. */
    val patches: Map<String, Map<String, Boolean>> = emptyMap(),
    /** By source, patch and option. */
    val options: Map<String, Map<String, Map<String, JsonElement>>> = emptyMap(),
    val popups: Set<String> = emptySet(),
    /** By key, whether a patch made for this very app is on. */
    val made: Map<String, Boolean> = emptyMap(),
    val label: String = "",
    /** Whose icon the app shows, or null for the original unless a patch was picked to change it. */
    val icon: IconChoice? = null,
    /** The picture of the user, already in the shape of an icon. */
    val iconFile: String = "",
    /**
     * Whether an app that is there with the signature of someone else stays, and the patched one goes
     * next to it. False replaces it, which takes removing it first.
     */
    val keepInstalled: Boolean = true
)

@Serializable
data class PopupLibrary(
    val popups: List<SavedPopup> = emptyList()
)

@Serializable
data class SavedPopup(
    val popup: Popup,
    val name: String = "",
    /** Goes into every app that is patched, without being asked for. */
    val everywhere: Boolean = false,
    val editedAt: Long = 0
)

@Serializable
enum class RunResult { SUCCESS, FAILED, CANCELLED }

/** One patching run, kept for good. */
@Serializable
data class HistoryEntry(
    val id: String,
    val time: Long,
    val result: RunResult,
    val packageName: String,
    val appName: String,
    val version: String,
    /** Patches can rename a package, so it can sit next to the original. */
    val outputPackage: String = packageName,
    val sources: List<UsedSource> = emptyList(),
    val popups: List<String> = emptyList(),
    val setup: AppSetup = AppSetup(),
    val tookMs: Long = 0,
    val sizeBytes: Long = 0,
    val error: String? = null,
    val installedAt: Long = 0
) {
    val patchCount get() = sources.sumOf { it.patches.size }
}

@Serializable
data class UsedSource(val id: String, val name: String, val version: String, val patches: List<String>)

/** Everything a backup restores. */
@Serializable
data class Backup(
    val format: Int = 1,
    val createdAt: Long,
    val settings: Settings,
    val sources: List<Source>,
    val setups: Map<String, AppSetup>,
    val popups: PopupLibrary,
    val history: List<HistoryEntry>
)
