package io.github.davidggjg.patchwork.engine

import app.morphe.patcher.patch.Patch
import app.morphe.patcher.patch.document
import app.morphe.patcher.patch.patch
import app.morphe.patcher.patch.resourceFile
import kotlinx.serialization.encodeToString
import org.w3c.dom.Element
import java.io.File
import java.security.MessageDigest
import java.util.UUID
import java.util.function.Supplier

private const val HOOK_PROVIDER = "io.github.davidggjg.patchwork.hook.HookProvider"
private const val HOOK_DEX = "patchwork/hook.bin"
private const val ASSETS = "assets/patchwork"

/** The patches of this project itself. They fit every app and need no source. */
internal object BuiltInPatches {
    /** The code that runs inside the app. Whoever depends on it, it is merged once. */
    val hook: Patch = patch(description = "The code of Patchwork") {
        extendWith(Supplier {
            checkNotNull(BuiltInPatches::class.java.classLoader.getResourceAsStream(HOOK_DEX)) { "The hook is missing" }
        })
        execute { }
    }

    /**
     * Puts [pack] into the app: its code, a provider that starts it, and the popups with their images
     * as assets. No code of the app is touched, which is why this works on any app and any version.
     */
    fun popups(pack: PopupPack): Patch = patch(name = "Patchwork popups", description = "Shows your own popups") {
        dependsOn(hook)

        execute {
            val packed = pack.copy(popups = pack.popups.map { popup ->
                val image = File(popup.image).takeIf { popup.image.isNotEmpty() && it.isFile }
                val placed = if (image == null) popup.copy(image = "") else {
                    val name = "${popup.id}.${image.extension.ifEmpty { "img" }}"
                    image.copyTo(resourceFile("$ASSETS/$name").apply { parentFile.mkdirs() }, overwrite = true)
                    popup.copy(image = "patchwork/$name")
                }
                placed.copy(revision = revisionOf(placed, image))
            })
            resourceFile("$ASSETS/dialogs.json").apply { parentFile.mkdirs() }
                .writeText(PatchworkJson.encodeToString(packed))

            document("AndroidManifest.xml").use { manifest ->
                val application = manifest.getElementsByTagName("application").item(0) as Element
                val providers = manifest.getElementsByTagName("provider")
                val existing = (0 until providers.length).map { providers.item(it) as Element }
                    .firstOrNull { it.getAttribute("android:name") == HOOK_PROVIDER }
                // An app that was patched before keeps its provider, but not necessarily as we need it
                val provider = existing ?: manifest.createElement("provider").also { application.appendChild(it) }
                provider.apply {
                    setAttribute("android:name", HOOK_PROVIDER)
                    // Two installed apps may not share an authority, and a patched copy may sit next to another
                    if (getAttribute("android:authorities").isBlank()) {
                        setAttribute("android:authorities", "patchwork.hook.${UUID.randomUUID().toString().replace("-", "")}")
                    }
                    setAttribute("android:exported", "false")
                    setAttribute("android:enabled", "true")
                    // The popups watch for screens, so the provider has to live where the screens do.
                    // An app whose first screen runs in a process of its own would never be seen otherwise.
                    val process = screenProcess(manifest, application)
                    if (process.isEmpty()) removeAttribute("android:process") else setAttribute("android:process", process)
                }
            }
        }
    }

    /** What a popup is, as a short fingerprint. Any change to it makes a new revision. */
    private fun revisionOf(popup: Popup, image: File?): String {
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update(PatchworkJson.encodeToString(popup.copy(revision = "")).toByteArray(Charsets.UTF_8))
        if (image != null) digest.update(image.readBytes())
        return digest.digest().joinToString("") { "%02x".format(it) }.take(16)
    }

    /** The process the first screen runs in, or empty for the app's own. */
    private fun screenProcess(manifest: org.w3c.dom.Document, application: Element): String {
        val activities = manifest.getElementsByTagName("activity")
        val launcher = (0 until activities.length).map { activities.item(it) as Element }.firstOrNull { activity ->
            val filters = activity.getElementsByTagName("intent-filter")
            (0 until filters.length).any { index ->
                val filter = filters.item(index) as Element
                val actions = filter.getElementsByTagName("action")
                val categories = filter.getElementsByTagName("category")
                (0 until actions.length).any {
                    (actions.item(it) as Element).getAttribute("android:name") == "android.intent.action.MAIN"
                } && (0 until categories.length).any {
                    (categories.item(it) as Element).getAttribute("android:name") == "android.intent.category.LAUNCHER"
                }
            }
        }
        if (launcher != null) {
            return launcher.getAttribute("android:process").takeIf { it.isNotEmpty() }
                ?: application.getAttribute("android:process")
        }
        // The way in can also be an alias of the first screen
        val aliases = manifest.getElementsByTagName("activity-alias")
        val target = (0 until aliases.length).map { aliases.item(it) as Element }
            .firstOrNull { it.getAttribute("android:targetActivity").isNotEmpty() }
            ?.getAttribute("android:targetActivity")
        val screen = (0 until activities.length).map { activities.item(it) as Element }
            .firstOrNull { it.getAttribute("android:name") == target }
        return screen?.getAttribute("android:process")?.takeIf { it.isNotEmpty() }
            ?: application.getAttribute("android:process")
    }
}
