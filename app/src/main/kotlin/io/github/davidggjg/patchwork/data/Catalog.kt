package io.github.davidggjg.patchwork.data

import android.content.Context
import android.util.Log
import io.github.davidggjg.patchwork.BuildConfig
import io.github.davidggjg.patchwork.engine.PatchworkJson
import io.github.davidggjg.patchwork.net.Http
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import java.io.File

/** Which source is best for which app, as `tools/build_catalog.py` ranked them. */
@Serializable
data class Catalog(
    val generated: String = "",
    val sources: List<CatalogSource> = emptyList(),
    val apps: List<CatalogApp> = emptyList(),
    /** Patterns of packages that are not listed, whichever source offers something for them. */
    val excluded: List<String> = emptyList()
) {
    private val byPackage by lazy { apps.associateBy { it.`package` } }
    private val exclusions by lazy { excluded.map { it.toRegex(RegexOption.IGNORE_CASE) } }

    fun isListed(packageName: String) = exclusions.none { it.matches(packageName) }

    fun app(packageName: String): CatalogApp? = byPackage[packageName]
}

@Serializable
data class CatalogSource(
    val url: String,
    val name: String,
    val owner: String = "",
    val description: String = "",
    val icon: String? = null,
    val stars: Int = 0,
    val version: String = "",
    val released: String = "",
    val patches: Int = 0,
    val official: Boolean = false
) {
    /** Half the sources are called "morphe-patches", so the owner is what tells them apart. */
    val title get() = if (name.contains("patches", true) && owner.isNotEmpty()) owner else name
}

@Serializable
data class CatalogApp(
    val `package`: String,
    val name: String,
    val icon: String? = null,
    /** Best first. */
    val sources: List<RankedSource> = emptyList()
)

@Serializable
data class RankedSource(
    /** The index in [Catalog.sources]. */
    val source: Int,
    val patches: Int,
    val score: Double = 0.0,
    val versions: List<String> = emptyList()
)

class CatalogRepository(private val context: Context, private val http: Http) {
    private val downloaded = File(context.filesDir, "catalog.json")
    private val state = MutableStateFlow(Catalog())
    val flow: StateFlow<Catalog> = state

    /** Reads the newer of the catalog that shipped and the one downloaded since. */
    fun load() {
        val shipped = context.assets.open("catalog.json").use { it.readBytes().decodeToString() }.let(::parse) ?: Catalog()
        val newer = downloaded.takeIf { it.isFile }?.readText()?.let(::parse)
        state.value = if (newer != null && newer.generated > shipped.generated) newer else shipped
    }

    /** Fetches the catalog the repository refreshes every week. */
    suspend fun refresh() {
        val text = http.text("https://raw.githubusercontent.com/${BuildConfig.REPOSITORY}/main/catalog/catalog.json")
        val fresh = parse(text) ?: return
        if (fresh.generated <= state.value.generated || fresh.apps.isEmpty()) return
        downloaded.writeText(text)
        state.value = fresh
    }

    private fun parse(text: String): Catalog? = try {
        PatchworkJson.decodeFromString<Catalog>(text)
    } catch (e: IllegalArgumentException) {
        Log.w("Catalog", "Unreadable catalog", e)
        null
    }
}
