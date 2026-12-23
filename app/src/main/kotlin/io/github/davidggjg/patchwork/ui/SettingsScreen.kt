@file:OptIn(ExperimentalMaterial3Api::class)

package io.github.davidggjg.patchwork.ui

import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Archive
import androidx.compose.material.icons.rounded.Badge
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.Compress
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Fingerprint
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.SpeakerNotesOff
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.VpnKey
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.os.LocaleListCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.davidggjg.patchwork.BuildConfig
import io.github.davidggjg.patchwork.R
import io.github.davidggjg.patchwork.apk.InstallResult
import io.github.davidggjg.patchwork.data.Settings
import io.github.davidggjg.patchwork.data.ThemeMode
import io.github.davidggjg.patchwork.net.Update
import io.github.davidggjg.patchwork.run.UpdateWorker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import kotlin.math.roundToInt

/** Something that needs a file and then a password for it. */
private enum class KeyTask(val title: Int, val text: Int, val writes: Boolean) {
    BACKUP(R.string.backup_create, R.string.password_new_text, true),
    RESTORE(R.string.backup_restore, R.string.password_backup_text, false),
    EXPORT_KEY(R.string.key_export, R.string.password_new_text, true),
    IMPORT_KEY(R.string.key_import, R.string.password_key_text, false)
}

private enum class Language(val tag: String, val label: Int) {
    SYSTEM("", R.string.language_system), HEBREW("iw", R.string.language_hebrew), ENGLISH("en", R.string.language_english)
}

@Composable
fun SettingsScreen() {
    val ui = LocalUi.current
    val container = ui.container
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val settings by container.settings.flow.collectAsStateWithLifecycle()
    fun change(block: Settings.() -> Settings) = container.settings.update(block)

    var task by remember { mutableStateOf(KeyTask.BACKUP) }
    var file by remember { mutableStateOf<Uri?>(null) }
    var busy by remember { mutableStateOf(false) }
    val create = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { file = it }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { file = it }
    fun start(next: KeyTask) {
        task = next
        when (next) {
            KeyTask.BACKUP -> create.launch("patchwork-backup.zip")
            KeyTask.EXPORT_KEY -> create.launch("patchwork-key.p12")
            else -> open.launch(arrayOf("*/*"))
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background, topBar = { Bar(stringResource(R.string.settings), ui::back) }
    ) { padding ->
        Column(
            Modifier.padding(padding).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            SectionTitle(stringResource(R.string.appearance))
            Patch {
                Label(Icons.Rounded.DarkMode, stringResource(R.string.theme))
                Choice(ThemeMode.entries, settings.theme, {
                    when (it) {
                        ThemeMode.SYSTEM -> R.string.theme_auto
                        ThemeMode.LIGHT -> R.string.theme_light
                        ThemeMode.DARK -> R.string.theme_dark
                    }
                }) { change { copy(theme = it) } }
                Label(Icons.Rounded.Language, stringResource(R.string.language), Modifier.padding(top = 16.dp))
                val tag = AppCompatDelegate.getApplicationLocales().toLanguageTags()
                val language = Language.entries.drop(1).firstOrNull { tag.startsWith(it.tag) || it == Language.HEBREW && tag.startsWith("he") } ?: Language.SYSTEM
                Choice(Language.entries, language, { it.label }) { AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(it.tag)) }
            }
            if (Build.VERSION.SDK_INT >= 31) Patch(padding = PaddingValues(0.dp)) {
                SwitchRow(stringResource(R.string.wallpaper_colors), settings.wallpaperColors, stringResource(R.string.wallpaper_colors_text), Icons.Rounded.Palette) {
                    change { copy(wallpaperColors = it) }
                }
            }

            SectionTitle(stringResource(R.string.signature_backup))
            Patch(padding = PaddingValues(0.dp), stitch = MaterialTheme.colorScheme.secondary.takeIf { !settings.keyBackedUp }) {
                val fingerprint by produceState<String?>(null, busy) { value = withContext(Dispatchers.IO) { container.ownCertificate() } }
                SettingRow(stringResource(R.string.backup_create), stringResource(R.string.backup_create_text), Icons.Rounded.Archive, !busy, { start(KeyTask.BACKUP) })
                SettingRow(stringResource(R.string.backup_restore), stringResource(R.string.backup_restore_text), Icons.Rounded.Restore, !busy, { start(KeyTask.RESTORE) })
                SettingRow(stringResource(R.string.key_export), stringResource(R.string.key_export_text), Icons.Rounded.Key, !busy, { start(KeyTask.EXPORT_KEY) })
                SettingRow(stringResource(R.string.key_import), stringResource(R.string.key_import_text), Icons.Rounded.VpnKey, !busy, { start(KeyTask.IMPORT_KEY) })
                SettingRow(
                    stringResource(R.string.fingerprint), fingerprint?.chunked(4)?.joinToString(" ") ?: stringResource(R.string.fingerprint_none), Icons.Rounded.Fingerprint,
                    onClick = fingerprint?.let { { context.copyText(it); ui.say(context.getString(R.string.copied)) } }
                )
            }

            SectionTitle(stringResource(R.string.patching))
            Patch(padding = PaddingValues(0.dp)) {
                SwitchRow(stringResource(R.string.own_popups), settings.onlyOwnPopups, stringResource(R.string.own_popups_text), Icons.Rounded.SpeakerNotesOff) { change { copy(onlyOwnPopups = it) } }
                SwitchRow(stringResource(R.string.own_packages), settings.ownPackages, stringResource(R.string.own_packages_text), Icons.Rounded.Badge) { change { copy(ownPackages = it) } }
                SwitchRow(stringResource(R.string.slim), settings.slimApks, stringResource(R.string.slim_text), Icons.Rounded.Compress) { change { copy(slimApks = it) } }
                var size by remember { mutableStateOf<Long?>(null) }
                produceState(0L, settings.keepOriginals) { size = withContext(Dispatchers.IO) { container.apks.originalsSize() } }
                SwitchRow(
                    stringResource(R.string.keep_originals), settings.keepOriginals,
                    stringResource(R.string.keep_originals_text, context.size(size ?: 0)), Icons.Rounded.Storage
                ) { on ->
                    change { copy(keepOriginals = on) }
                    if (!on) {
                        container.apks.forgetOriginals()
                        container.chosen.value = emptyMap()
                        size = 0
                    }
                }
                Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                    Label(Icons.Rounded.Memory, stringResource(R.string.heap))
                    Text(
                        if (settings.engineHeapMb == 0) stringResource(R.string.heap_auto) else "${settings.engineHeapMb} MB",
                        style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.secondary
                    )
                    // Half a gigabyte a step, from "automatic" to three gigabytes
                    Slider(settings.engineHeapMb / 512f, { change { copy(engineHeapMb = it.roundToInt() * 512) } }, valueRange = 0f..6f, steps = 5)
                }
            }

            SectionTitle(stringResource(R.string.updates))
            Patch(padding = PaddingValues(0.dp)) {
                SwitchRow(stringResource(R.string.background_updates), settings.backgroundUpdates, stringResource(R.string.background_updates_text), Icons.Rounded.Notifications) {
                    change { copy(backgroundUpdates = it) }
                    UpdateWorker.schedule(context, it)
                }
                SettingRow(stringResource(R.string.check_app_update), BuildConfig.VERSION_NAME.isolated(), Icons.Rounded.SystemUpdate, !busy, {
                    busy = true
                    scope.launch {
                        try {
                            val update = container.selfUpdate.check()
                            change { copy(skippedUpdate = 0) }
                            ui.say(context.getString(if (update == null) R.string.app_up_to_date else R.string.app_update_found, update?.versionName.orEmpty()))
                        } catch (e: IOException) {
                            ui.say(e.message ?: e.toString())
                        } finally {
                            busy = false
                        }
                    }
                })
                val update by container.selfUpdate.flow.collectAsStateWithLifecycle()
                update?.let { Column(Modifier.padding(12.dp)) { SelfUpdateNotice(it) } }
            }
            Patch(Modifier.padding(top = 8.dp, bottom = 24.dp), padding = PaddingValues(0.dp)) {
                SettingRow(stringResource(R.string.about), stringResource(R.string.about_text), Icons.Rounded.Info, onClick = { ui.go("about") })
            }
        }
    }

    file?.let { uri ->
        PasswordDialog(task, { file = null }) { password ->
            file = null
            busy = true
            container.scope.launch {
                try {
                    when (task) {
                        KeyTask.BACKUP -> container.backups.export(uri, password)
                        KeyTask.RESTORE -> container.backups.import(uri, password)
                        KeyTask.EXPORT_KEY -> container.backups.exportKey(uri, password)
                        KeyTask.IMPORT_KEY -> container.backups.importKey(uri, password)
                    }
                    ui.say(context.getString(if (task.writes) R.string.saved else R.string.restored))
                } catch (e: Exception) {
                    ui.say(context.getString(R.string.key_task_failed, e.message ?: e.toString()))
                } finally {
                    busy = false
                }
            }
        }
    }
}

@Composable
private fun Label(icon: androidx.compose.ui.graphics.vector.ImageVector, text: String, modifier: Modifier = Modifier) =
    Row(modifier.padding(bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, Modifier.size(22.dp), tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.width(16.dp))
        Text(text, style = MaterialTheme.typography.bodyLarge)
    }

@Composable
private fun PasswordDialog(task: KeyTask, onDismiss: () -> Unit, onDone: (String) -> Unit) {
    var password by remember { mutableStateOf("") }
    var again by remember { mutableStateOf("") }
    val isShort = task.writes && password.length < 6
    val differs = task.writes && again != password
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(task.title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(stringResource(task.text))
                PasswordField(password, stringResource(R.string.password), stringResource(R.string.password_short).takeIf { isShort && password.isNotEmpty() }) { password = it }
                if (task.writes) PasswordField(again, stringResource(R.string.password_again), stringResource(R.string.password_differs).takeIf { differs && again.isNotEmpty() }) { again = it }
            }
        },
        confirmButton = { TextButton({ onDone(password) }, enabled = !isShort && !differs) { Text(stringResource(R.string.done)) } },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.cancel)) } }
    )
}

@Composable
private fun PasswordField(value: String, label: String, problem: String?, onChange: (String) -> Unit) = androidx.compose.material3.OutlinedTextField(
    value, onChange, Modifier.fillMaxWidth(), label = { Text(label) }, singleLine = true, isError = problem != null,
    supportingText = problem?.let { { Text(it) } }, visualTransformation = PasswordVisualTransformation(),
    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = KeyboardType.Password), shape = MaterialTheme.shapes.small
)

/** Offers the new version of this app, downloads it and hands it to the system. */
@Composable
fun SelfUpdateNotice(update: Update) {
    val ui = LocalUi.current
    val container = ui.container
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var progress by remember { mutableStateOf<Float?>(null) }
    Notice(
        Icons.Rounded.SystemUpdate, stringResource(R.string.app_update, update.versionName),
        progress?.let { "${(it * 100).toInt()}%" } ?: plain(update.notes).take(400).ifBlank { null },
        actions = {
            if (progress == null) {
                NoticeButton(stringResource(R.string.later)) { container.settings.update { it.copy(skippedUpdate = update.versionCode) } }
                NoticeButton(stringResource(R.string.update)) {
                    progress = 0f
                    scope.launch {
                        try {
                            val file = container.selfUpdate.download(update) { done, total -> if (total > 0) progress = done / total.toFloat() }
                            val result = container.installer.install(file, context.packageName)
                            if (result is InstallResult.Failed) ui.say(context.getString(R.string.install_failed, result.message))
                        } catch (e: IOException) {
                            ui.say(e.message ?: e.toString())
                        } finally {
                            progress = null
                        }
                    }
                }
            } else CircularProgressIndicator(Modifier.padding(bottom = 10.dp).size(22.dp), strokeWidth = 2.5.dp)
        }
    )
}

@Composable
fun AboutScreen() {
    val ui = LocalUi.current
    val context = LocalContext.current
    Scaffold(containerColor = MaterialTheme.colorScheme.background, topBar = { Bar(stringResource(R.string.about), ui::back) }) { padding ->
        Column(
            Modifier.padding(padding).verticalScroll(rememberScrollState()).padding(16.dp).navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                Image(painterResource(R.drawable.ic_mark), null, Modifier.size(132.dp))
                Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineMedium)
                Text(BuildConfig.VERSION_NAME.isolated(), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(stringResource(R.string.about_app), Modifier.padding(top = 12.dp), style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
            }
            Patch(padding = PaddingValues(0.dp)) {
                SettingRow(stringResource(R.string.source_code), "github.com/${BuildConfig.REPOSITORY}", Icons.Rounded.Code, onClick = { context.openWeb("https://github.com/${BuildConfig.REPOSITORY}") })
                SettingRow(stringResource(R.string.releases), stringResource(R.string.releases_text), Icons.Rounded.Download, onClick = { context.openWeb("https://github.com/${BuildConfig.REPOSITORY}/releases") })
            }
            SectionTitle(stringResource(R.string.built_on))
            Text(stringResource(R.string.built_on_text), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Patch(padding = PaddingValues(vertical = 4.dp)) {
                CREDITS.forEach { (name, license, url) -> SettingRow(name, license, onClick = { context.openWeb(url) }) }
            }
            Text(stringResource(R.string.not_affiliated), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

private val CREDITS = listOf(
    Triple("Morphe Patcher", "GPL-3.0", "https://github.com/MorpheApp/morphe-patcher"),
    Triple("ReVanced Patcher", "GPL-3.0", "https://github.com/ReVanced/revanced-patcher"),
    Triple("Patch Bundle Registry", "patch-bundles.jmancentral.com", "https://patch-bundles.jmancentral.com"),
    Triple("smali / dexlib2", "BSD-3-Clause", "https://github.com/google/smali"),
    Triple("R8 / D8", "BSD-3-Clause", "https://r8.googlesource.com/r8"),
    Triple("Jetpack Compose, AndroidX", "Apache-2.0", "https://developer.android.com/jetpack"),
    Triple("Kotlin", "Apache-2.0", "https://kotlinlang.org"),
    Triple("OkHttp", "Apache-2.0", "https://square.github.io/okhttp"),
    Triple("Coil", "Apache-2.0", "https://coil-kt.github.io/coil"),
    Triple("Rubik", "OFL-1.1", "https://github.com/googlefonts/rubik")
)
