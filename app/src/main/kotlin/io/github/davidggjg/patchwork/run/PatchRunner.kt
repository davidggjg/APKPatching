package io.github.davidggjg.patchwork.run

import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import androidx.annotation.VisibleForTesting
import androidx.core.content.ContextCompat
import io.github.davidggjg.patchwork.Container
import io.github.davidggjg.patchwork.apk.ApkFile
import io.github.davidggjg.patchwork.data.AppPlan
import io.github.davidggjg.patchwork.data.AppSetup
import io.github.davidggjg.patchwork.data.HistoryEntry
import io.github.davidggjg.patchwork.data.MADE
import io.github.davidggjg.patchwork.data.RunResult
import io.github.davidggjg.patchwork.data.UsedSource
import io.github.davidggjg.patchwork.engine.BundleSelection
import io.github.davidggjg.patchwork.engine.DeviceRef
import io.github.davidggjg.patchwork.engine.EngineEvent
import io.github.davidggjg.patchwork.engine.IconChoice
import io.github.davidggjg.patchwork.engine.PatchRequest
import io.github.davidggjg.patchwork.engine.PatchworkJson
import io.github.davidggjg.patchwork.engine.Popup
import io.github.davidggjg.patchwork.engine.PopupPack
import io.github.davidggjg.patchwork.engine.Stage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.util.UUID

/** Everything decided before a run starts. */
data class RunPlan(
    val apk: ApkFile,
    val appName: String,
    val setup: AppSetup,
    val plan: AppPlan,
    val popups: List<Popup>
) {
    val sources: List<UsedSource>
        get() = plan.sources.filter { it.active }.map { source ->
            UsedSource(
                source.loaded.source.id, source.loaded.source.name, source.loaded.source.version.orEmpty(),
                source.patches.filter { it.selected }.map { it.key }
            )
        }.plus(UsedSource(MADE, MADE, apk.version, made.map { it.key })).filter { it.patches.isNotEmpty() }

    val made get() = plan.made.filter { it.selected }.map { it.patch }

    /** The same run with [patch] left out, of [sourceName] when that is known. */
    fun without(patch: String, sourceName: String?): RunPlan = copy(
        plan = plan.copy(made = plan.made.map { if (sourceName == null && it.patch.key == patch) it.copy(selected = false) else it }, sources = plan.sources.map { source ->
            if (sourceName != null && source.loaded.source.name != sourceName) source
            else source.copy(patches = source.patches.map { if (it.key == patch) it.copy(selected = false) else it })
        })
    )

    val icon get() = plan.iconFor(setup)

    val isEmpty get() = sources.isEmpty() && popups.isEmpty() && setup.label.isBlank() && icon != IconChoice.CUSTOM
}

data class RunState(
    val id: String,
    val plan: RunPlan,
    val stage: Stage = Stage.LOAD,
    /** 0 to 1 within the stage, or null while that is not known. */
    val fraction: Float? = null,
    val detail: String? = null,
    val patchesDone: Int = 0,
    val patchesTotal: Int = 0,
    val usedMb: Long = 0,
    val maxMb: Long = 0,
    val log: List<String> = emptyList(),
    val finished: HistoryEntry? = null,
    /** The patch that failed, when it was one, to offer the run without it. */
    val failedPatch: EngineEvent.Failed? = null
) {
    val isRunning get() = finished == null

    /** 0 to 1 over the whole run, by what the stages usually take. */
    val overall: Float
        get() {
            if (finished != null) return 1f
            val within = if (stage == Stage.PATCH && patchesTotal > 0) patchesDone / patchesTotal.toFloat() else fraction ?: 0f
            val before = Stage.entries.take(stage.ordinal).sumOf { WEIGHTS.getValue(it).toDouble() }.toFloat()
            return (before + WEIGHTS.getValue(stage) * within.coerceIn(0f, 1f)).coerceIn(0f, 1f)
        }

    private companion object {
        val WEIGHTS = mapOf(Stage.LOAD to .08f, Stage.PREPARE to .12f, Stage.PATCH to .45f, Stage.BUILD to .28f, Stage.SIGN to .07f)
    }
}

/** The one run there can be at a time. It lives on when the screen is left. */
class PatchRunner(private val context: Context, private val container: Container) {
    private val engine = EngineRunner(context)
    private val state = MutableStateFlow<RunState?>(null)
    val flow: StateFlow<RunState?> = state
    private var job: Job? = null

    fun patchedFile(id: String) = File(context.filesDir, "patched/$id.apk")
    fun logFile(id: String) = File(context.filesDir, "logs/$id.txt")

    fun start(plan: RunPlan) {
        if (state.value?.isRunning == true) return
        state.value = RunState(id = UUID.randomUUID().toString(), plan = plan, patchesTotal = plan.sources.sumOf { it.patches.size })
        // Holds the app in the foreground for as long as the run takes
        ContextCompat.startForegroundService(context, Intent(context, PatchService::class.java))
        job = container.scope.launch { execute() }
    }

    fun cancel() {
        job?.cancel()
    }

    @VisibleForTesting
    internal fun show(run: RunState) {
        state.value = run
    }

    /** Forgets a finished run, so the next visit starts over. */
    fun clear() = state.update { it?.takeIf { run -> run.isRunning } }

    private suspend fun execute() {
        val run = state.value ?: return
        val request = File(context.cacheDir, "request-${run.id}.json")
        val output = patchedFile(run.id)
        val log = mutableListOf<String>()
        var outcome: EngineEvent? = null
        val started = System.currentTimeMillis()
        try {
            request.writeText(PatchworkJson.encodeToString(PatchRequest.serializer(), requestFor(run.plan, output)))
            engine.run(request, container.settings.value.engineHeapMb) { event ->
                if (event is EngineEvent.Done || event is EngineEvent.Failed) outcome = event
                state.update { it?.after(event) }
                event.asLogLine()?.let { synchronized(log) { log += it } }
            }
            finish(run, outcome, started)
        } catch (e: CancellationException) {
            finish(run, null, started)
            throw e
        } catch (e: Exception) {
            // The pipe to the engine breaks when a run is cancelled, which is not a failure
            if (job?.isCancelled == true) return finish(run, null, started)
            Log.e(TAG, "The run failed", e)
            finish(run, EngineEvent.Failed(e.message ?: e.toString(), e.stackTraceToString()), started)
        } finally {
            request.delete()
            logFile(run.id).apply { parentFile?.mkdirs() }.writeText(synchronized(log) { log.joinToString("\n") })
        }
    }

    private fun requestFor(plan: RunPlan, output: File): PatchRequest {
        val configuration = context.resources.configuration
        val place = container.placeFor(plan.apk.packageName, plan.setup)
        return PatchRequest(
            inputFile = plan.apk.path,
            outputFile = output.path,
            workDir = File(context.cacheDir, "work").path,
            packageName = plan.apk.packageName,
            bundles = plan.plan.sources.filter { it.active }.mapNotNull { source ->
                val patches = source.patches.filter { it.selected }.mapTo(LinkedHashSet()) { it.key }
                if (patches.isEmpty()) return@mapNotNull null
                val origin = source.loaded.source
                BundleSelection(origin.name, container.sources.bundleFile(origin).path, patches, plan.setup.options[origin.id].orEmpty())
            },
            popups = plan.popups.takeIf { it.isNotEmpty() }?.let(::PopupPack),
            made = plan.made,
            appLabel = plan.setup.label.trim().ifEmpty { null },
            keystore = container.keystore,
            device = DeviceRef(
                abis = Build.SUPPORTED_ABIS.toList(),
                locales = (0 until configuration.locales.size()).map { configuration.locales[it].toLanguageTag() },
                densityDpi = configuration.densityDpi
            ),
            slim = container.settings.value.slimApks,
            guardDialogs = container.settings.value.onlyOwnPopups,
            ownPackage = container.settings.value.ownPackages,
            ownName = place.ownName,
            separate = place.separate,
            icon = plan.icon,
            iconFile = plan.setup.iconFile.takeIf { plan.icon == IconChoice.CUSTOM }
        )
    }

    private fun finish(run: RunState, outcome: EngineEvent?, started: Long) {
        val done = outcome as? EngineEvent.Done
        val failed = outcome as? EngineEvent.Failed
        val plan = run.plan
        val entry = HistoryEntry(
            id = run.id,
            time = System.currentTimeMillis(),
            result = if (done != null) RunResult.SUCCESS else if (failed != null) RunResult.FAILED else RunResult.CANCELLED,
            packageName = plan.apk.packageName,
            appName = plan.setup.label.trim().ifEmpty { plan.appName },
            version = plan.apk.version,
            outputPackage = done?.packageName ?: plan.apk.packageName,
            sources = plan.sources,
            popups = plan.popups.map { it.title.ifBlank { it.message }.take(60) },
            setup = plan.setup,
            tookMs = done?.tookMs ?: (System.currentTimeMillis() - started),
            sizeBytes = done?.sizeBytes ?: 0,
            error = failed?.message
        )
        if (done == null) patchedFile(run.id).delete()
        container.history.update { history ->
            // The newest APK of an app is the one worth its space
            if (done != null) history.filter { it.outputPackage == entry.outputPackage }.forEach { patchedFile(it.id).delete() }
            (listOf(entry) + history).take(MAX_HISTORY)
        }
        if (!container.settings.value.keepOriginals && done != null) container.apks.forgetOriginal(plan.apk.packageName)
        state.update { it?.copy(finished = entry, failedPatch = failed?.takeIf { failure -> failure.patch != null }) }
    }

    private fun RunState.after(event: EngineEvent): RunState = when (event) {
        is EngineEvent.StageStarted -> copy(stage = event.stage, fraction = null, detail = null)
        is EngineEvent.Progress -> copy(
            stage = event.stage,
            fraction = if (event.total > 0) event.done.toFloat() / event.total else null,
            detail = event.detail
        )
        is EngineEvent.PatchFinished -> copy(patchesDone = event.done, patchesTotal = event.total, detail = event.patch)
        is EngineEvent.Memory -> copy(usedMb = event.usedMb, maxMb = event.maxMb)
        else -> this
    }.let { next -> event.asLogLine()?.let { next.copy(log = (next.log + it).takeLast(MAX_LINES)) } ?: next }

    private fun EngineEvent.asLogLine(): String? = when (this) {
        is EngineEvent.Ready -> "Engine ready: $vm, heap $heapMb MB, Android ${Build.VERSION.SDK_INT}, ${Build.SUPPORTED_ABIS.first()}"
        is EngineEvent.Log -> if (level == "INFO") message else "[$level] $message"
        is EngineEvent.StageStarted -> "── ${stage.name.lowercase()}"
        is EngineEvent.PatchFinished -> "✓ $patch${source?.let { "  · $it" }.orEmpty()}"
        is EngineEvent.Done -> "Done in ${tookMs / 1000}s, ${sizeBytes / 1024 / 1024} MB"
        is EngineEvent.Failed -> "✗ $message\n$stackTrace".trim()
        is EngineEvent.Progress, is EngineEvent.Memory -> null
    }

    private companion object {
        const val TAG = "PatchRunner"
        const val MAX_LINES = 400
        const val MAX_HISTORY = 500
    }
}
