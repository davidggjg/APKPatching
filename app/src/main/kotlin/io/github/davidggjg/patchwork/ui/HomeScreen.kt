@file:OptIn(ExperimentalMaterial3Api::class)

package io.github.davidggjg.patchwork.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SearchOff
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.davidggjg.patchwork.R
import io.github.davidggjg.patchwork.data.ListedApp
import io.github.davidggjg.patchwork.data.RunResult
import kotlinx.coroutines.launch

@Composable
fun HomeScreen() {
    val ui = LocalUi.current
    val container = ui.container
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val apps by container.directory.apps.collectAsStateWithLifecycle()
    val settings by container.settings.flow.collectAsStateWithLifecycle()
    val history by container.history.flow.collectAsStateWithLifecycle()
    val run by container.runner.flow.collectAsStateWithLifecycle()
    val update by container.selfUpdate.flow.collectAsStateWithLifecycle()
    var query by rememberSaveable { mutableStateOf("") }
    var pickInstalled by rememberSaveable { mutableStateOf(false) }

    val pickFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            ui.say(context.getString(R.string.reading_file))
            try {
                val apk = container.apks.takeDocument(uri)
                container.choose(apk)
                ui.openApp(apk.packageName)
            } catch (e: Exception) {
                ui.say(e.message ?: e.toString())
            }
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets(0),
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Image(painterResource(R.drawable.ic_mark), null, Modifier.size(44.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineSmall)
                    }
                },
                actions = {
                    IconButton({ ui.go("settings") }) { Icon(Icons.Rounded.Settings, stringResource(R.string.settings)) }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background)
            )
        }
    ) { padding ->
        val list = apps
        val wanted = query.trim()
        val shown = remember(list, wanted) {
            list.orEmpty().filter { wanted.isEmpty() || it.name.contains(wanted, true) || it.packageName.contains(wanted, true) }
        }
        val patched = shown.filter { it.patched != null }
        val onDevice = shown.filter { it.patched == null && it.installed != null }
        val others = shown.filter { it.patched == null && it.installed == null }

        LazyColumn(
            Modifier.padding(padding), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            item("search") { SearchField(query, stringResource(R.string.search_apps)) { query = it } }

            run?.takeIf { it.isRunning }?.let { current ->
                item("run") {
                    Patch(onClick = { ui.go("run") }, stitch = MaterialTheme.colorScheme.secondary) {
                        Text(stringResource(R.string.notify_running, current.plan.appName), style = MaterialTheme.typography.titleSmall)
                        StitchProgress(current.overall, Modifier.padding(top = 4.dp))
                    }
                }
            }
            update?.takeIf { it.versionCode != settings.skippedUpdate }?.let { newer ->
                item("update") { SelfUpdateNotice(newer) }
            }
            if (!settings.keyBackedUp && history.any { it.result == RunResult.SUCCESS }) item("key") {
                Notice(
                    Icons.Rounded.Key, stringResource(R.string.key_reminder), stringResource(R.string.key_reminder_text),
                    kind = NoticeKind.WARNING, actions = { NoticeButton(stringResource(R.string.back_up)) { ui.go("settings") } }
                )
            }

            if (list == null) item("loading") { Loading() }

            if (patched.isNotEmpty()) {
                item("patched") { SectionTitle(stringResource(R.string.patched_apps)) }
                items(patched, { it.packageName }) { app -> PatchedCard(app) { ui.openApp(app.packageName) } }
            }
            if (onDevice.isNotEmpty()) {
                item("device") { SectionTitle(stringResource(R.string.on_your_phone)) }
                items(onDevice, { it.packageName }) { app -> AppRow(app) { ui.openApp(app.packageName) } }
            }
            if (list != null && wanted.isEmpty()) item("any") {
                Patch(color = MaterialTheme.colorScheme.primaryContainer, modifier = Modifier.padding(top = 8.dp)) {
                    Text(stringResource(R.string.any_app), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onPrimaryContainer)
                    Text(
                        stringResource(R.string.any_app_text), Modifier.padding(top = 2.dp, bottom = 12.dp),
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button({ pickInstalled = true }, Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 12.dp)) {
                            Icon(Icons.Rounded.PhoneAndroid, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.installed_app), maxLines = 1)
                        }
                        OutlinedButton(
                            { pickFile.launch(arrayOf("*/*")) }, Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 12.dp),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.onPrimaryContainer)
                        ) {
                            Icon(Icons.Rounded.FolderOpen, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.apk_file), maxLines = 1)
                        }
                    }
                }
            }
            if (others.isNotEmpty()) {
                item("others") {
                    SectionTitle(stringResource(R.string.all_apps)) {
                        Text(
                            others.size.toString(), style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                items(others, { it.packageName }) { app -> AppRow(app) { ui.openApp(app.packageName) } }
            }
            if (list != null && shown.isEmpty()) item("none") {
                Empty(Icons.Rounded.SearchOff, stringResource(R.string.no_app_found), stringResource(R.string.no_app_found_text)) {
                    Button({ pickInstalled = true }) { Text(stringResource(R.string.installed_app)) }
                }
            }
        }
    }

    if (pickInstalled) InstalledPicker({ pickInstalled = false }) { packageName ->
        pickInstalled = false
        ui.openApp(packageName)
    }
}

@Composable
fun SearchField(query: String, hint: String, onChange: (String) -> Unit) = TextField(
    query, onChange, Modifier.fillMaxWidth(), singleLine = true, shape = CircleShape,
    placeholder = { Text(hint) },
    leadingIcon = { Icon(Icons.Rounded.Search, null) },
    trailingIcon = {
        if (query.isNotEmpty()) IconButton({ onChange("") }) { Icon(Icons.Rounded.Close, stringResource(R.string.clear)) }
    },
    colors = TextFieldDefaults.colors(
        focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
        focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow
    )
)

@Composable
private fun PatchedCard(app: ListedApp, onClick: () -> Unit) {
    val entry = app.patched ?: return
    Patch(onClick = onClick, stitch = MaterialTheme.colorScheme.secondary, padding = PaddingValues(18.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            AppIcon(entry.outputPackage, app.name, app.icon, 52.dp)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(entry.appName, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    "${entry.version.isolated()} · ${pluralStringResource(R.plurals.patches, entry.patchCount, entry.patchCount)}",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis
                )
                if (app.updates.isNotEmpty()) {
                    Spacer(Modifier.height(6.dp))
                    ThreadTag(stringResource(R.string.new_patches), Icons.Rounded.SystemUpdate)
                }
            }
        }
    }
}

@Composable
private fun AppRow(app: ListedApp, onClick: () -> Unit) = Patch(onClick = onClick, padding = PaddingValues(12.dp)) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        AppIcon(app.packageName, app.name, app.icon, 46.dp)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(app.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                listOfNotNull(app.sourceName?.isolated(), pluralStringResource(R.plurals.patches, app.patches, app.patches)).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1, overflow = TextOverflow.Ellipsis
            )
        }
        if (app.sourceCount > 1) {
            Spacer(Modifier.width(8.dp))
            Tag(pluralStringResource(R.plurals.sources, app.sourceCount, app.sourceCount))
        }
    }
}

/** Any app of the device, for popups and patches that fit every app. */
@Composable
private fun InstalledPicker(onDismiss: () -> Unit, onPick: (String) -> Unit) = ModalBottomSheet(onDismiss) {
    val installed by LocalUi.current.container.directory.installedApps.collectAsStateWithLifecycle()
    var query by rememberSaveable { mutableStateOf("") }
    Column(Modifier.padding(horizontal = 16.dp)) {
        Text(stringResource(R.string.installed_app), Modifier.padding(bottom = 12.dp), style = MaterialTheme.typography.titleLarge)
        SearchField(query, stringResource(R.string.search_apps)) { query = it }
    }
    LazyColumn(contentPadding = PaddingValues(vertical = 8.dp)) {
        val shown = installed.orEmpty().filter { it.label.contains(query.trim(), true) || it.packageName.contains(query.trim(), true) }
        items(shown, { it.packageName }) { app ->
            SettingRowWithIcon(app.packageName, app.label, app.version) { onPick(app.packageName) }
        }
    }
}

@Composable
private fun SettingRowWithIcon(packageName: String, title: String, text: String, onClick: () -> Unit) = Patch(
    onClick = onClick, color = Color.Transparent, padding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        AppIcon(packageName, title, size = 40.dp)
        Spacer(Modifier.width(14.dp))
        Column {
            Text(title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
