package io.github.davidggjg.patchwork.engine

import app.morphe.patcher.Patcher
import app.morphe.patcher.PatcherConfig
import app.morphe.patcher.PatcherProgress
import app.morphe.patcher.PatcherTask
import app.morphe.patcher.apk.ApkManifest
import app.morphe.patcher.apk.ApkMerger
import app.morphe.patcher.apk.SplitArchive
import app.morphe.patcher.apk.TargetDevice
import app.morphe.patcher.patch.Patch
import app.morphe.patcher.resource.CpuArchitecture
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.io.File
import java.util.zip.ZipFile

/** A patch did not work out, as opposed to the engine or the APK. */
class PatchFailure(val patch: String, val source: String?, cause: Throwable) :
    Exception("The patch \"$patch\" failed: ${cause.message ?: cause}", cause)

/** One run, from an APK or a split archive and a choice of patches to a signed APK. */
class Engine internal constructor(
    private val request: PatchRequest,
    /** Patches that come from no file, for tests. */
    private val extra: List<Patch>,
    private val emit: (EngineEvent) -> Unit
) {
    constructor(request: PatchRequest, emit: (EngineEvent) -> Unit) : this(request, emptyList(), emit)

    private class Chosen(val key: String, val source: String?, val patch: Patch)

    private val workDir = File(request.workDir)
    private val device = TargetDevice(request.device.abis, request.device.locales, request.device.densityDpi)

    suspend fun run(): EngineEvent.Done {
        val started = System.currentTimeMillis()
        workDir.deleteRecursively()
        check(workDir.mkdirs()) { "Cannot create $workDir" }
        try {
            stage(Stage.LOAD)
            val chosen = choosePatches()

            stage(Stage.PREPARE)
            val (apk, obbFiles) = prepareInput(File(request.inputFile))

            val unsigned = workDir.resolve("unsigned.apk")
            val packageName = patch(apk, obbFiles, chosen, unsigned)

            stage(Stage.SIGN)
            val output = File(request.outputFile).apply { absoluteFile.parentFile.mkdirs() }
            Keystores.sign(unsigned, output, request.keystore)
            return EngineEvent.Done(output.path, packageName, output.length(), System.currentTimeMillis() - started)
        } finally {
            // Patches may leave folders without write access behind
            workDir.walkTopDown().forEach { it.setWritable(true) }
            workDir.deleteRecursively()
        }
    }

    private fun stage(stage: Stage) = emit(EngineEvent.StageStarted(stage))

    private fun choosePatches(): List<Chosen> {
        val fromBundles = request.bundles.flatMapIndexed { index, bundle ->
            emit(EngineEvent.Progress(Stage.LOAD, index.toLong(), request.bundles.size.toLong(), bundle.sourceName))
            val patches = loadPatches(File(bundle.file)).keyedFor(request.packageName)
            val missing = bundle.patches - patches.keys
            check(missing.isEmpty()) { "${bundle.sourceName} no longer has: ${missing.joinToString()}" }
            patches.filterKeys { it in bundle.patches }.map { (key, patch) ->
                patch.applyOptions(bundle.options[key].orEmpty().withOriginalIcon(patch))
                Chosen(key, bundle.sourceName, patch)
            }
        }
        val builtIn = listOfNotNull(request.popups?.takeIf { it.popups.isNotEmpty() }?.let(BuiltInPatches::popups))
        extra.forEach { it.applyOptions(emptyMap<String, JsonElement>().withOriginalIcon(it)) }
        val made = MadePatches.of(request.made, request.packageName).map { (made, patch) -> Chosen(made.key, null, patch) }
        return (fromBundles + made + (extra + builtIn).map { Chosen(it.name!!, null, it) }).also {
            check(it.isNotEmpty() || !request.appLabel.isNullOrBlank() || request.icon == IconChoice.CUSTOM || request.separate) { "Nothing was chosen to patch" }
        }
    }

    /**
     * Patches that bring icons of their own mostly offer the original one as well. Asking for it keeps
     * them from switching to theirs while the app runs, which no change to the manifest could prevent.
     */
    private fun Map<String, JsonElement>.withOriginalIcon(patch: Patch): Map<String, JsonElement> {
        if (request.icon == IconChoice.PATCHES) return this
        val option = patch.options.values.firstOrNull { it.key in ICON_OPTIONS && it.values?.values?.contains(ORIGINAL_ICON) == true }
        return if (option == null || option.key in this) this else this + (option.key to JsonPrimitive(ORIGINAL_ICON))
    }

    private fun prepareInput(input: File): Pair<File, Map<String, File>> {
        check(input.isFile) { "The APK is gone: $input" }
        if (!SplitArchive.isSplitArchive(input)) return input to emptyMap()
        val merged = ApkMerger().mergeBundle(input, workDir.resolve("merge").apply { mkdirs() }, device.takeIf { request.slim }) { step ->
            val detail = when (step) {
                is ApkMerger.Step.Merging -> step.moduleName
                else -> null
            }
            emit(EngineEvent.Progress(Stage.PREPARE, 0, 0, detail))
        }
        return merged.apk to merged.obbFiles
    }

    private suspend fun patch(apk: File, obbFiles: Map<String, File>, chosen: List<Chosen>, output: File): String {
        val byPatch = chosen.associateBy { it.patch }
        val config = PatcherConfig(
            apkFile = apk,
            temporaryFilesPath = workDir.resolve("patcher"),
            keepArchitectures = if (request.slim) keptArchitectures(apk) else emptySet(),
            fileWorkspacePath = workDir.resolve("workspace").apply { mkdirs() },
            progress = PatcherProgress { task, done, total ->
                emit(EngineEvent.Progress(if (task in BUILD_TASKS) Stage.BUILD else Stage.PATCH, done, total))
            },
            obbFiles = obbFiles
        )
        return Patcher(config).use { patcher ->
            stage(Stage.PATCH)
            patcher += chosen.mapTo(LinkedHashSet()) { it.patch }.apply { add(finishing(apk)) }
            var done = 0
            patcher().collect { result ->
                val patch = byPatch[result.patch]
                result.exception?.let { cause ->
                    throw PatchFailure(patch?.key ?: result.patch.toString(), patch?.source, cause)
                }
                if (patch != null) emit(EngineEvent.PatchFinished(patch.key, patch.source, ++done, chosen.size))
            }
            stage(Stage.BUILD)
            patcher.writeApk(output)
            verifyPopups(output)
            ApkManifest.of(output).packageName
        }
    }

    /**
     * A run that was asked for popups and quietly produced an app without them is the worst kind of
     * failure: everything looks fine until the app is opened. Say so here instead.
     */
    private fun verifyPopups(output: File) {
        val wanted = request.popups?.popups?.takeIf { it.isNotEmpty() } ?: return
        ZipFile(output).use { zip ->
            val config = zip.getEntry("assets/patchwork/dialogs.json")
            check(config != null) { "The popups did not make it into the app" }
            val written = zip.getInputStream(config).bufferedReader().readText()
            check(wanted.all { "\"${it.id}\"" in written }) { "Not all popups made it into the app" }
            val hook = zip.entries().asSequence()
                .filter { it.name.matches(Regex("classes\\d*\\.dex")) }
                .any { entry ->
                    zip.getInputStream(entry).readBytes()
                        .toString(Charsets.ISO_8859_1)
                        .contains("io/github/davidggjg/patchwork/hook/HookProvider")
                }
            check(hook) { "The code that shows the popups did not make it into the app" }
        }
    }

    private fun finishing(apk: File): Patch {
        // Our own patches open no dialogs that would have to ask
        val foreign = request.bundles.isNotEmpty() || extra.isNotEmpty()
        val chosenNames = request.bundles.flatMap { it.options.values }.flatMap { it.values }
            .mapNotNullTo(HashSet()) { (it as? JsonPrimitive)?.contentOrNull }
        val identity = Identity(request.icon, request.iconFile?.let(::File), request.appLabel?.trim()?.ifEmpty { null })
        return finishingPatch(apk, request, foreign && request.guardDialogs, chosenNames, identity)
    }

    /** The best of the device's architectures the APK has code for, or none when it has none to choose from. */
    private fun keptArchitectures(apk: File): Set<CpuArchitecture> {
        val shipped = ZipFile(apk).use { zip ->
            zip.entries().asSequence().map { it.name }
                .filter { it.startsWith("lib/") && it.endsWith(".so") }
                .mapTo(HashSet()) { it.substringAfter('/').substringBefore('/') }
        }
        val best = request.device.abis.firstOrNull { it in shipped } ?: return emptySet()
        return CpuArchitecture.entries.filterTo(LinkedHashSet()) { it.arch == best }
    }

    private companion object {
        val ICON_OPTIONS = setOf("appIcon", "app_icon")
        const val ORIGINAL_ICON = "original"
        val BUILD_TASKS = setOf(PatcherTask.COMPILING_DEX, PatcherTask.COMPILING_RESOURCES, PatcherTask.WRITING_APK)
    }
}
