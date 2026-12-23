package io.github.davidggjg.patchwork.engine

import app.morphe.patcher.patch.Patch
import app.morphe.patcher.patch.document
import app.morphe.patcher.patch.patch
import app.morphe.patcher.patch.resourceFile
import kotlinx.serialization.encodeToString
import org.w3c.dom.Element
import java.io.File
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
                    ?: return@map popup.copy(image = "")
                val name = "${popup.id}.${image.extension.ifEmpty { "img" }}"
                image.copyTo(resourceFile("$ASSETS/$name").apply { parentFile.mkdirs() }, overwrite = true)
                popup.copy(image = "patchwork/$name")
            })
            resourceFile("$ASSETS/dialogs.json").apply { parentFile.mkdirs() }
                .writeText(PatchworkJson.encodeToString(packed))

            document("AndroidManifest.xml").use { manifest ->
                val application = manifest.getElementsByTagName("application").item(0) as Element
                val providers = manifest.getElementsByTagName("provider")
                val existing = (0 until providers.length).map { providers.item(it) as Element }
                    .firstOrNull { it.getAttribute("android:name") == HOOK_PROVIDER }
                if (existing != null) return@use // An app that was patched before
                application.appendChild(manifest.createElement("provider").apply {
                    setAttribute("android:name", HOOK_PROVIDER)
                    // Two installed apps may not share an authority, and a patched copy may sit next to another
                    setAttribute("android:authorities", "patchwork.hook.${UUID.randomUUID().toString().replace("-", "")}")
                    setAttribute("android:exported", "false")
                })
            }
        }
    }

    /** Names the app [label] in the launcher. */
    fun label(label: String): Patch = patch(name = "Patchwork label", description = "Renames the app") {
        execute {
            document("AndroidManifest.xml").use { manifest ->
                val application = manifest.getElementsByTagName("application").item(0) as Element
                val old = application.getAttribute("android:label")
                application.setAttribute("android:label", label)
                // A launcher entry that names itself after the app follows it
                listOf("activity", "activity-alias").forEach { tag ->
                    val nodes = manifest.getElementsByTagName(tag)
                    for (i in 0 until nodes.length) {
                        val entry = nodes.item(i) as Element
                        if (entry.hasAttribute("android:label") && entry.isLauncher() || entry.getAttribute("android:label") == old && old.isNotEmpty()) {
                            entry.setAttribute("android:label", label)
                        }
                    }
                }
            }
        }
    }

    private fun Element.isLauncher(): Boolean {
        val categories = getElementsByTagName("category")
        return (0 until categories.length).any {
            (categories.item(it) as Element).getAttribute("android:name") == "android.intent.category.LAUNCHER"
        }
    }
}
