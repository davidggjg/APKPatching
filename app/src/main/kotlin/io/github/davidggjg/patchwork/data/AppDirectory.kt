package io.github.davidggjg.patchwork.data

import io.github.davidggjg.patchwork.Container
import io.github.davidggjg.patchwork.apk.InstalledApp
import io.github.davidggjg.patchwork.run.currentlyInstalled
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn

/** An app as the home screen lists it. */
data class ListedApp(
    val packageName: String,
    val name: String,
    val icon: String?,
    val color: Int?,
    val installed: InstalledApp?,
    /** The last run, if its result is what is installed now. */
    val patched: HistoryEntry?,
    /** The sources of that run that have something newer by now. */
    val updates: List<Source>,
    /** What the best source has for it. */
    val patches: Int,
    val sourceName: String?,
    val sourceCount: Int
)

/** Puts together what the catalog, the sources, the device and the history know about apps. */
class AppDirectory(private val container: Container) {
    private val installed = MutableStateFlow<List<InstalledApp>?>(null)

    /** The apps with an icon in the launcher, null until they were read. */
    val installedApps: StateFlow<List<InstalledApp>?> = installed

    suspend fun refreshInstalled() {
        installed.value = container.apks.launchable()
    }

    val apps: StateFlow<List<ListedApp>?> = combine(
        container.catalog.flow, container.sources.flow, installed, container.history.flow
    ) { catalog, sources, installed, history ->
        if (installed == null || catalog.apps.isEmpty()) null else list(catalog, sources, installed, history)
    }.flowOn(Dispatchers.Default).stateIn(container.scope, SharingStarted.Eagerly, null)

    private class Offer(val name: String?, val color: Int?, var patches: Int)

    private fun list(
        catalog: Catalog, sources: List<LoadedSource>, installed: List<InstalledApp>, history: List<HistoryEntry>
    ): List<ListedApp> {
        val onDevice = installed.associateBy { it.packageName }
        val patched = history.currentlyInstalled().filter { entry ->
            container.apks.installed(entry.outputPackage)?.let(container::isPatched) == true
        }.associateBy { it.packageName }

        // What the sources of the user add to the catalog, which may be ones the catalog never heard of
        val offers = HashMap<String, MutableMap<LoadedSource, Offer>>()
        for (source in sources) if (source.isUsable) for (patch in source.info!!.patches) for (app in patch.apps.distinctBy { it.packageName }) {
            offers.getOrPut(app.packageName) { LinkedHashMap() }.getOrPut(source) { Offer(app.name, app.color, 0) }.patches++
        }

        return (catalog.apps.map { it.`package` } + offers.keys.filter(catalog::isListed) + patched.keys).distinct().map { packageName ->
            val entry = catalog.app(packageName)
            val own = offers[packageName].orEmpty()
            val ranked = entry?.sources?.firstOrNull()
            val best = own.maxByOrNull { it.value.patches }
            val device = onDevice[packageName] ?: patched[packageName]?.let { onDevice[it.outputPackage] }
            ListedApp(
                packageName = packageName,
                name = entry?.name ?: own.values.firstNotNullOfOrNull { it.name } ?: device?.label ?: packageName,
                icon = entry?.icon,
                color = own.values.firstNotNullOfOrNull { it.color },
                installed = device,
                patched = patched[packageName],
                updates = patched[packageName]?.let(container::updatesFor).orEmpty(),
                patches = ranked?.patches ?: best?.value?.patches ?: 0,
                sourceName = ranked?.let { catalog.sources[it.source].title } ?: best?.key?.source?.name,
                sourceCount = maxOf(entry?.sources?.size ?: 0, own.size)
            )
        }
    }
}
