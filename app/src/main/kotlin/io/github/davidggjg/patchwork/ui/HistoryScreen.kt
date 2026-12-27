package io.github.davidggjg.patchwork.ui

import android.text.format.DateUtils
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Error
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.davidggjg.patchwork.R
import io.github.davidggjg.patchwork.data.HistoryEntry
import io.github.davidggjg.patchwork.data.MADE
import io.github.davidggjg.patchwork.data.RunResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun HistoryScreen() {
    val ui = LocalUi.current
    val history by ui.container.history.flow.collectAsStateWithLifecycle()
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background, contentWindowInsets = WindowInsets(0),
        topBar = { Bar(stringResource(R.string.tab_history)) }
    ) { padding ->
        if (history.isEmpty()) {
            Empty(Icons.Rounded.History, stringResource(R.string.no_history), stringResource(R.string.no_history_text), Modifier.padding(padding))
            return@Scaffold
        }
        val context = LocalContext.current
        val days = remember(history) {
            history.groupBy {
                DateUtils.formatDateTime(context, it.time, DateUtils.FORMAT_SHOW_WEEKDAY or DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_YEAR)
            }
        }
        LazyColumn(
            Modifier.padding(padding), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            days.forEach { (day, entries) ->
                item(day) { SectionTitle(day) }
                items(entries, { it.id }) { entry -> EntryRow(entry) { ui.go("history/${entry.id}") } }
            }
        }
    }
}

@Composable
private fun EntryRow(entry: HistoryEntry, onClick: () -> Unit) = Patch(onClick = onClick, padding = PaddingValues(12.dp)) {
    val context = LocalContext.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        AppIcon(entry.packageName, entry.appName, size = 44.dp)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(entry.appName, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                "${DateUtils.formatDateTime(context, entry.time, DateUtils.FORMAT_SHOW_TIME)} · ${entry.version.isolated()} · " +
                    pluralStringResource(R.plurals.patches, entry.patchCount, entry.patchCount),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1, overflow = TextOverflow.Ellipsis
            )
        }
        ResultIcon(entry.result)
    }
}

@Composable
private fun ResultIcon(result: RunResult) = when (result) {
    RunResult.SUCCESS -> Icon(Icons.Rounded.CheckCircle, stringResource(R.string.result_success), tint = MaterialTheme.colorScheme.tertiary)
    RunResult.FAILED -> Icon(Icons.Rounded.Error, stringResource(R.string.result_failed), tint = MaterialTheme.colorScheme.error)
    RunResult.CANCELLED -> Icon(Icons.Rounded.Stop, stringResource(R.string.run_cancelled), tint = MaterialTheme.colorScheme.outline)
}

@Composable
fun HistoryEntryScreen(id: String) {
    val ui = LocalUi.current
    val container = ui.container
    val context = LocalContext.current
    val history by container.history.flow.collectAsStateWithLifecycle()
    var deleting by remember { mutableStateOf(false) }
    val entry = history.firstOrNull { it.id == id }
    if (entry == null) {
        LaunchedEffect(Unit) { ui.back() }
        return
    }
    val actions = rememberApkActions()
    val save = rememberSaver(actions, entry)
    val hasFile = remember(history) { actions.file(entry).isFile }
    val log by produceState("") {
        value = withContext(Dispatchers.IO) { container.runner.logFile(id).takeIf { it.isFile }?.readText().orEmpty() }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            Bar(entry.appName, ui::back, DateUtils.formatDateTime(context, entry.time, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME)) {
                IconButton({ deleting = true }) { Icon(Icons.Rounded.Delete, stringResource(R.string.delete)) }
            }
        }
    ) { padding ->
        Column(
            Modifier.padding(padding).verticalScroll(rememberScrollState()).padding(16.dp).navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Patch(stitch = MaterialTheme.colorScheme.secondary, padding = PaddingValues(20.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    AppIcon(entry.packageName, entry.appName, size = 56.dp)
                    Spacer(Modifier.width(16.dp))
                    Column(Modifier.weight(1f)) {
                        Text(entry.appName, style = MaterialTheme.typography.titleLarge)
                        Text(entry.outputPackage, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    ResultIcon(entry.result)
                }
                HorizontalDivider(Modifier.padding(vertical = 14.dp), color = MaterialTheme.colorScheme.outlineVariant)
                Fact(stringResource(R.string.version), entry.version.isolated())
                if (entry.sizeBytes > 0) Fact(stringResource(R.string.size), context.size(entry.sizeBytes))
                Fact(stringResource(R.string.duration), stringResource(R.string.seconds, entry.tookMs / 1000))
                if (entry.installedAt > 0) Fact(stringResource(R.string.installed_on), DateUtils.formatDateTime(context, entry.installedAt, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME))
                entry.error?.let { Text(it, Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error) }
            }
            if (hasFile) {
                Button({ actions.install(entry) }, Modifier.fillMaxWidth(), enabled = !actions.busy) {
                    Text(stringResource(if (entry.installedAt > 0) R.string.install_again else R.string.install))
                }
                ShareRow(entry, actions, save)
            }
            OutlinedButton({
                container.editSetup(entry.packageName) { entry.setup }
                ui.openApp(entry.packageName)
            }, Modifier.fillMaxWidth()) { Text(stringResource(R.string.patch_again)) }

            if (entry.sources.isNotEmpty()) SectionTitle(stringResource(R.string.what_changed))
            entry.sources.forEach { source ->
                Patch {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(if (source.id == MADE) stringResource(R.string.made_for_app) else source.name, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                        Tag(source.version)
                    }
                    Spacer(Modifier.padding(top = 8.dp))
                    source.patches.forEach { patch -> Text("•  ${patchName(patch, source.id == MADE)}", Modifier.padding(vertical = 2.dp), style = MaterialTheme.typography.bodyMedium) }
                }
            }
            if (entry.popups.isNotEmpty()) Patch {
                Text(stringResource(R.string.tab_popups), Modifier.padding(bottom = 8.dp), style = MaterialTheme.typography.titleSmall)
                entry.popups.forEach { Text("•  $it", Modifier.padding(vertical = 2.dp), style = MaterialTheme.typography.bodyMedium) }
            }
            if (log.isNotBlank()) LogCard(log, openAtFirst = entry.result == RunResult.FAILED)
        }
    }
    if (deleting) Confirm(
        stringResource(R.string.delete_entry), stringResource(R.string.delete_entry_text), stringResource(R.string.delete),
        { deleting = false }, dangerous = true
    ) {
        container.runner.patchedFile(id).delete()
        container.runner.logFile(id).delete()
        container.history.update { list -> list.filter { it.id != id } }
    }
}

@Composable
private fun Fact(name: String, value: String) = Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
    Text(name, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Text(value, style = MaterialTheme.typography.bodyMedium)
}
