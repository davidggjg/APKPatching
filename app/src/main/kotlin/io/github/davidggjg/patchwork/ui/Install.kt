package io.github.davidggjg.patchwork.ui

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.content.FileProvider
import io.github.davidggjg.patchwork.R
import io.github.davidggjg.patchwork.apk.InstallResult
import io.github.davidggjg.patchwork.data.HistoryEntry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

/** What can be done with the APK of a run. */
class ApkActions(private val ui: Ui, private val context: android.content.Context, private val scope: CoroutineScope) {
    var busy by mutableStateOf(false)
        private set

    /** The entry whose app sits on the device with another signature. */
    var conflict by mutableStateOf<HistoryEntry?>(null)

    private val container get() = ui.container
    fun file(entry: HistoryEntry) = container.runner.patchedFile(entry.id)

    fun install(entry: HistoryEntry, replacing: Boolean = false) = work {
        if (replacing) when (val removed = container.installer.uninstall(entry.outputPackage)) {
            is InstallResult.Success -> {}
            is InstallResult.Failed -> return@work ui.say(removed.message)
            else -> return@work
        } else if (container.apks.installed(entry.outputPackage)?.let(container::isPatched) == false) {
            // Android would refuse, but only after the user agreed to the update
            conflict = entry
            return@work
        }
        when (val result = container.installer.install(file(entry), entry.outputPackage)) {
            is InstallResult.Success -> {
                container.history.update { list ->
                    list.map {
                        if (it.id == entry.id) it.copy(installedAt = System.currentTimeMillis())
                        else if (it.outputPackage == entry.outputPackage) it.copy(installedAt = 0) else it
                    }
                }
                container.directory.refreshInstalled()
                ui.say(context.getString(R.string.installed_ok, entry.appName))
            }
            is InstallResult.Conflict -> conflict = entry
            is InstallResult.Failed -> ui.say(context.getString(R.string.install_failed, result.message))
            is InstallResult.Cancelled -> {}
        }
    }

    fun share(entry: HistoryEntry) = work {
        val folder = File(context.cacheDir, "shared")
        val copy = File(folder, fileName(entry))
        withContext(Dispatchers.IO) {
            folder.deleteRecursively()
            file(entry).copyTo(copy)
        }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", copy)
        context.startActivity(
            Intent.createChooser(
                Intent(Intent.ACTION_SEND).setType(APK).putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), null
            )
        )
    }

    fun save(entry: HistoryEntry, target: Uri) = work {
        withContext(Dispatchers.IO) {
            val output = context.contentResolver.openOutputStream(target, "wt") ?: throw IOException("Cannot write there")
            output.use { to -> file(entry).inputStream().use { it.copyTo(to) } }
        }
        ui.say(context.getString(R.string.saved))
    }

    private fun work(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                block()
            } catch (e: IOException) {
                ui.say(e.message ?: e.toString())
            } finally {
                busy = false
            }
        }
    }

    companion object {
        const val APK = "application/vnd.android.package-archive"
        fun fileName(entry: HistoryEntry) = "${entry.appName}-${entry.version}-patched.apk".replace(Regex("[\\\\/:*?\"<>|\\s]+"), "-")
    }
}

/** Brings along the question an installation may have to ask. */
@Composable
fun rememberApkActions(): ApkActions {
    val ui = LocalUi.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val actions = remember { ApkActions(ui, context, scope) }
    actions.conflict?.let { entry ->
        ConflictDialog(entry, { actions.conflict = null }, { actions.install(entry, replacing = true) }) {
            // Once more, under a name that leaves the other app alone
            ui.container.editSetup(entry.packageName) { it.copy(keepInstalled = true) }
            ui.openApp(entry.packageName)
        }
    }
    return actions
}

@Composable
private fun ConflictDialog(entry: HistoryEntry, onDismiss: () -> Unit, onReplace: () -> Unit, onSeparate: () -> Unit) = AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(stringResource(R.string.replace_title, entry.appName)) },
    text = { Text(stringResource(R.string.replace_text)) },
    confirmButton = { TextButton({ onDismiss(); onSeparate() }) { Text(stringResource(R.string.place_next)) } },
    dismissButton = {
        TextButton({ onDismiss(); onReplace() }) { Text(stringResource(R.string.replace), color = MaterialTheme.colorScheme.error) }
    }
)

@Composable
fun rememberSaver(actions: ApkActions, entry: HistoryEntry): () -> Unit {
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(ApkActions.APK)) { uri ->
        if (uri != null) actions.save(entry, uri)
    }
    return { launcher.launch(ApkActions.fileName(entry)) }
}
