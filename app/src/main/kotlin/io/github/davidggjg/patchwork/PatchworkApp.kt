package io.github.davidggjg.patchwork

import android.app.Application
import android.content.Context
import android.os.Build
import android.os.Process
import android.util.Log
import coil.ImageLoader
import coil.ImageLoaderFactory
import io.github.davidggjg.patchwork.apk.ApkFile
import io.github.davidggjg.patchwork.apk.Apks
import io.github.davidggjg.patchwork.apk.InstalledApp
import io.github.davidggjg.patchwork.apk.Installer
import io.github.davidggjg.patchwork.data.AppDirectory
import io.github.davidggjg.patchwork.data.AppPlan
import io.github.davidggjg.patchwork.data.AppSetup
import io.github.davidggjg.patchwork.data.BackupManager
import io.github.davidggjg.patchwork.data.CatalogRepository
import io.github.davidggjg.patchwork.data.HistoryEntry
import io.github.davidggjg.patchwork.data.JsonStore
import io.github.davidggjg.patchwork.data.OptionFiles
import io.github.davidggjg.patchwork.data.Planner
import io.github.davidggjg.patchwork.data.Learner
import io.github.davidggjg.patchwork.data.PopupLibrary
import io.github.davidggjg.patchwork.data.Settings
import io.github.davidggjg.patchwork.data.Source
import io.github.davidggjg.patchwork.data.SourceRepository
import io.github.davidggjg.patchwork.data.TranslationRepository
import io.github.davidggjg.patchwork.engine.KeystoreRef
import io.github.davidggjg.patchwork.engine.Keystores
import io.github.davidggjg.patchwork.engine.Popup
import io.github.davidggjg.patchwork.engine.ownPackageOf
import io.github.davidggjg.patchwork.net.ApkDownloads
import io.github.davidggjg.patchwork.net.Http
import io.github.davidggjg.patchwork.net.SelfUpdate
import io.github.davidggjg.patchwork.run.Notifications
import io.github.davidggjg.patchwork.run.PatchRunner
import io.github.davidggjg.patchwork.run.UpdateWorker
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import java.io.File
import java.io.FileInputStream

class PatchworkApp : Application(), ImageLoaderFactory {
    val container by lazy { Container(this) }

    override fun onCreate() {
        super.onCreate()
        // The engine has a process of its own, which has no use for any of this
        if (processName() != packageName) return
        Notifications.createChannels(this)
        container.start()
    }

    override fun newImageLoader() = ImageLoader.Builder(this).crossfade(true).respectCacheHeaders(false).build()

    private fun processName(): String =
        if (Build.VERSION.SDK_INT >= 28) getProcessName()
        else FileInputStream("/proc/${Process.myPid()}/cmdline").use { it.readBytes().decodeToString().trimEnd('\u0000') }
}

/** @param ownName The name of ours that is free, or that an earlier patched version has. */
data class Place(val separate: Boolean, val ownName: String)

/** Everything that lives as long as the app does. */
class Container(private val context: Context) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default + CoroutineExceptionHandler { _, e -> Log.e("Patchwork", "Unexpected", e) })

    private val stateFolder = File(context.filesDir, "state").apply { mkdirs() }
    val settings = JsonStore(File(stateFolder, "settings.json"), Settings.serializer(), Settings(), scope)
    val setups = JsonStore(
        File(stateFolder, "setups.json"), MapSerializer(String.serializer(), AppSetup.serializer()), emptyMap(), scope
    )
    val popups = JsonStore(File(stateFolder, "popups.json"), PopupLibrary.serializer(), PopupLibrary(), scope)
    val history = JsonStore(File(stateFolder, "history.json"), ListSerializer(HistoryEntry.serializer()), emptyList(), scope)
    val sourceStore = JsonStore(File(stateFolder, "sources.json"), ListSerializer(Source.serializer()), emptyList(), scope)

    /**
     * The key all patched apps are signed with. The password only satisfies the format: the file sits
     * in the private storage of the app, and an export gets a password from the user.
     */
    val keystore = KeystoreRef(File(context.filesDir, "signing").apply { mkdirs() }.resolve("key.p12").path, "patchwork", "patchwork")

    val http = Http()
    val catalog = CatalogRepository(context, http)
    val translations = TranslationRepository(context, http)
    val sources = SourceRepository(context, http, sourceStore, scope)
    val apks = Apks(context)
    val installer = Installer(context)
    val downloads = ApkDownloads(http, apks, scope)
    val selfUpdate = SelfUpdate(context, http)
    val learner = Learner(File(context.filesDir, "learned"), scope)
    val directory = AppDirectory(this)
    val runner = PatchRunner(context, this)
    val backups = BackupManager(context, this)
    val optionFiles = OptionFiles(context)

    /** The APK at hand for each app, from wherever it came. */
    val chosen = MutableStateFlow<Map<String, ApkFile>>(emptyMap())

    fun choose(apk: ApkFile) = chosen.update { it + (apk.packageName to apk) }

    fun start() {
        scope.launch(Dispatchers.IO) { catalog.load() }
        scope.launch(Dispatchers.IO) { translations.load() }
        scope.launch { sources.start() }
        scope.launch { directory.refreshInstalled() }
        scope.launch(Dispatchers.IO) { File(context.cacheDir, "work").deleteRecursively() }
        UpdateWorker.schedule(context, settings.value.backgroundUpdates)
    }

    fun setup(packageName: String) = setups.value[packageName] ?: AppSetup()

    fun editSetup(packageName: String, change: (AppSetup) -> AppSetup) =
        setups.update { it + (packageName to change(it[packageName] ?: AppSetup())) }

    fun plan(packageName: String, setup: AppSetup = setup(packageName)): AppPlan =
        Planner.plan(packageName, setup, sources.flow.value, catalog.flow.value, Build.VERSION.SDK_INT, learner.of(packageName)?.report)

    fun popupsFor(setup: AppSetup): List<Popup> =
        popups.value.popups.filter { it.everywhere || it.popup.id in setup.popups }.map { it.popup }

    /** Whether [app] was signed here, so it is a patched one already. */
    fun isPatched(app: InstalledApp): Boolean = ownCertificate()?.let { it in app.certificates } == true

    /**
     * Where a patched [packageName] goes. Every patched app has our signature, and Android updates an app
     * only with the signature it has. So what was installed from elsewhere stays, and the patched app goes
     * next to it under a name of ours, where every later version updates it.
     */
    fun placeFor(packageName: String, setup: AppSetup): Place {
        val name = generateSequence(1) { it + 1 }.map { ownPackageOf(packageName, it) }
            .first { apks.installed(it)?.let(::isPatched) != false }
        val foreign = apks.installed(packageName)?.let(::isPatched) == false
        return Place(separate = setup.keepInstalled && (foreign || apks.installed(name) != null), ownName = name)
    }

    /** Null as long as nothing was signed yet. */
    fun ownCertificate(): String? =
        if (File(keystore.file).isFile) runCatching { Keystores.fingerprint(keystore) }.getOrNull() else null

    /**
     * The sources that have a newer version than the one the app was last patched with. Compared by
     * version alone, as few sources say which of their patches changed.
     */
    fun updatesFor(entry: HistoryEntry): List<Source> {
        val current = sources.flow.value.associateBy { it.source.id }
        return entry.sources.mapNotNull { used ->
            current[used.id]?.source?.takeIf { it.enabled && it.version != null && it.version != used.version }
        }
    }
}
