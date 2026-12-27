package io.github.davidggjg.patchwork.data

import io.github.davidggjg.patchwork.engine.BundleInspector
import io.github.davidggjg.patchwork.engine.AppReport
import io.github.davidggjg.patchwork.engine.IconChoice
import io.github.davidggjg.patchwork.engine.MadePatch
import io.github.davidggjg.patchwork.engine.PatchInfo
import io.github.davidggjg.patchwork.engine.VersionSupport

/** A patch as it stands for one app. */
data class PlannedPatch(
    val sourceId: String,
    val key: String,
    val info: PatchInfo,
    val selected: Boolean
)

/** A source as it stands for one app. */
data class PlannedSource(
    val loaded: LoadedSource,
    /** Whether its patches are used. */
    val active: Boolean,
    val recommended: Boolean,
    val patches: List<PlannedPatch>
) {
    val own get() = patches.filter { !it.info.isUniversal }
    val universal get() = patches.filter { it.info.isUniversal }
}

data class VersionChoice(
    val version: String,
    /** How many of the chosen patches support it. */
    val supported: Int,
    val total: Int,
    val experimental: Boolean,
    val minSdk: Int?
) {
    val isFull get() = supported == total
}

/** What patching one app comes down to, worked out from its [AppSetup] and the sources. */
data class AppPlan(
    val packageName: String,
    val sources: List<PlannedSource>,
    /** The versions to patch, best first. Empty when any version will do. */
    val versions: List<VersionChoice>,
    val color: Int?,
    val name: String?,
    val signatures: Set<String>,
    /** What was made of the app itself, next to what the sources have for it. */
    val made: List<PlannedMade> = emptyList()
) {
    /** Whether someone made patches for this app in particular. */
    val isKnown get() = sources.any { it.own.isNotEmpty() }
    val patchCount get() = selected.size + made.count { it.selected }

    val selected get() = sources.filter { it.active }.flatMap { source -> source.patches.filter { it.selected } }
    val recommendedVersion get() = versions.firstOrNull()?.version

    /** A patch that is off until someone wants it, and is about the icon or the name, was picked for just that. */
    fun iconFor(setup: AppSetup): IconChoice = when {
        setup.icon == IconChoice.CUSTOM && setup.iconFile.isEmpty() -> IconChoice.ORIGINAL
        setup.icon != null -> setup.icon
        selected.any { !it.info.enabled && LOOKS.containsMatchIn(it.info.name) } -> IconChoice.PATCHES
        else -> IconChoice.ORIGINAL
    }

    fun supports(version: String) = versions.isEmpty() || versions.any { it.version == version && it.isFull }
}

data class PlannedMade(val patch: MadePatch, val selected: Boolean)

/** Stands for the patches made for an app where others have the id of a source. */
const val MADE = "made"

private val LOOKS = Regex("(app|launcher|custom) icon|branding|app name", RegexOption.IGNORE_CASE)

object Planner {
    /** @param sdk The Android version of the device, which some versions of an app are too new for. */
    fun plan(packageName: String, setup: AppSetup, sources: List<LoadedSource>, catalog: Catalog, sdk: Int, report: AppReport? = null): AppPlan {
        val usable = sources.filter { it.isUsable }
        val keyed = usable.associate { it.source.id to BundleInspector.keyed(it.info!!.patches, packageName) }
        val recommended = recommend(packageName, usable, catalog)
        val active = setup.sources ?: setOfNotNull(recommended)

        val planned = usable.mapNotNull { loaded ->
            val patches = keyed.getValue(loaded.source.id)
            if (patches.isEmpty()) return@mapNotNull null
            val overrides = setup.patches[loaded.source.id].orEmpty()
            PlannedSource(
                loaded = loaded,
                active = loaded.source.id in active,
                recommended = loaded.source.id == recommended,
                patches = patches.map { (key, info) ->
                    // A patch for every app is an extra to ask for, whatever its source thinks
                    val default = info.enabled && !info.isUniversal
                    PlannedPatch(loaded.source.id, key, info, info.required || overrides[key] ?: default)
                }
            )
        }.sortedWith(compareByDescending<PlannedSource> { it.recommended }.thenByDescending { it.own.size })

        val chosen = planned.filter { it.active }.flatMap { source -> source.patches.filter { it.selected } }.map { it.info }
        // Next to patches of someone who knows the app they are an extra to ask for
        val alone = planned.none { it.active && it.own.isNotEmpty() }
        val support = planned.flatMap { it.patches }.flatMap { it.info.apps }.filter { it.packageName == packageName }
        return AppPlan(
            packageName = packageName,
            sources = planned,
            versions = rankVersions(packageName, chosen, sdk),
            color = support.firstNotNullOfOrNull { it.color },
            name = support.firstNotNullOfOrNull { it.name },
            signatures = support.flatMapTo(LinkedHashSet()) { it.signatures },
            made = report?.patches.orEmpty().map { PlannedMade(it, setup.made[it.key] ?: (alone && it.recommended)) }
        )
    }

    /** The source ranked best for the app, or the one with the most patches of its own for it. */
    fun recommend(packageName: String, usable: List<LoadedSource>, catalog: Catalog): String? {
        val own = usable.associateWith { loaded -> loaded.info!!.patches.count { !it.isUniversal && it.fits(packageName) } }
            .filterValues { it > 0 }
        val ranked = catalog.app(packageName)?.sources?.map { catalog.sources[it.source].url.lowercase() }.orEmpty()
        return own.keys.minWithOrNull(
            compareBy({ ranked.indexOf(it.source.url.lowercase()).takeIf { index -> index >= 0 } ?: Int.MAX_VALUE }, { -own.getValue(it) })
        )?.source?.id
    }

    private fun rankVersions(packageName: String, chosen: List<PatchInfo>, sdk: Int): List<VersionChoice> {
        // One patch can name an app twice, for its phone and its TV build
        val limited: List<List<VersionSupport>> = chosen.mapNotNull { patch ->
            val entries = patch.apps.filter { it.packageName == packageName }
            if (entries.isEmpty() || entries.any { it.versions.isEmpty() }) null else entries.flatMap { it.versions }
        }
        if (limited.isEmpty()) return emptyList()
        return limited.flatten().groupBy { it.version }.map { (version, support) ->
            VersionChoice(
                version = version,
                supported = limited.count { patch -> patch.any { it.version == version } },
                total = limited.size,
                experimental = support.any { it.experimental },
                minSdk = support.mapNotNull { it.minSdk }.maxOrNull()
            )
        }.filter { it.minSdk == null || it.minSdk <= sdk }.sortedWith(
            compareByDescending<VersionChoice> { it.supported }
                .thenBy { it.experimental }
                .thenComparing({ it.version }, compareVersions.reversed())
        )
    }

    /** Orders versions by their numbers, so 9.10 comes after 9.9. */
    val compareVersions = Comparator<String> { a, b ->
        val left = a.numbers()
        val right = b.numbers()
        (0 until maxOf(left.size, right.size)).firstNotNullOfOrNull { i ->
            (left.getOrElse(i) { 0L }).compareTo(right.getOrElse(i) { 0L }).takeIf { it != 0 }
        } ?: a.compareTo(b)
    }

    private fun String.numbers() = Regex("\\d+").findAll(this).map { it.value.take(18).toLong() }.toList()
}
