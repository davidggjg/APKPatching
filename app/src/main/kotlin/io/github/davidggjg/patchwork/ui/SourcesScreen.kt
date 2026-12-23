@file:OptIn(ExperimentalMaterial3Api::class)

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
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Error
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Verified
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.davidggjg.patchwork.R
import io.github.davidggjg.patchwork.data.CatalogSource
import io.github.davidggjg.patchwork.data.LoadedSource
import kotlinx.coroutines.launch

@Composable
fun SourcesScreen() {
    val ui = LocalUi.current
    val container = ui.container
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val sources by container.sources.flow.collectAsStateWithLifecycle()
    val catalog by container.catalog.flow.collectAsStateWithLifecycle()
    var refreshing by remember { mutableStateOf(false) }
    var adding by rememberSaveable { mutableStateOf(false) }

    fun refresh() = scope.launch {
        refreshing = true
        val updated = container.sources.refresh()
        runCatching { container.catalog.refresh() }
        runCatching { container.translations.refresh() }
        refreshing = false
        ui.say(
            if (updated.isEmpty()) context.getString(R.string.all_up_to_date)
            else context.getString(R.string.sources_updated, updated.joinToString())
        )
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background, contentWindowInsets = WindowInsets(0),
        topBar = {
            Bar(stringResource(R.string.tab_sources)) {
                IconButton({ refresh() }, enabled = !refreshing) { Icon(Icons.Rounded.Refresh, stringResource(R.string.check_updates)) }
                IconButton({ adding = true }) { Icon(Icons.Rounded.Add, stringResource(R.string.add_by_address)) }
            }
        }
    ) { padding ->
        PullToRefreshBox(refreshing, { refresh() }, Modifier.padding(padding)) {
            LazyColumn(
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                item("explore") {
                    Patch(
                        onClick = { ui.go("catalog") }, color = MaterialTheme.colorScheme.secondaryContainer,
                        stitch = MaterialTheme.colorScheme.secondary, padding = PaddingValues(18.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.Explore, null, Modifier.size(28.dp), tint = MaterialTheme.colorScheme.onSecondaryContainer)
                            Spacer(Modifier.width(14.dp))
                            Column {
                                Text(stringResource(R.string.discover), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSecondaryContainer)
                                Text(
                                    stringResource(R.string.discover_text, catalog.sources.size, catalog.apps.size),
                                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSecondaryContainer
                                )
                            }
                        }
                    }
                }
                item("mine") { SectionTitle(stringResource(R.string.my_sources)) }
                items(sources, { it.source.id }) { loaded ->
                    SourceRow(loaded, { ui.go("source/${loaded.source.id}") }) { container.sources.setEnabled(loaded.source.id, it) }
                }
            }
        }
    }

    if (adding) AddByAddress({ adding = false }) { url ->
        val source = container.sources.add(url)
        container.scope.launch { container.sources.refresh(source.id) }
    }
}

@Composable
private fun SourceRow(loaded: LoadedSource, onClick: () -> Unit, onToggle: (Boolean) -> Unit) = Patch(onClick = onClick, padding = PaddingValues(12.dp)) {
    val source = loaded.source
    Row(verticalAlignment = Alignment.CenterVertically) {
        RemoteIcon(source.icon, source.name, 44.dp)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(source.name, Modifier.weight(1f, false), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (source.official) Icon(Icons.Rounded.Verified, null, Modifier.padding(start = 4.dp).size(16.dp), tint = MaterialTheme.colorScheme.tertiary)
            }
            val patches = loaded.info?.patches?.size ?: 0
            Text(
                when {
                    loaded.error != null -> loaded.error
                    loaded.info != null -> pluralStringResource(R.plurals.patches, patches, patches) + " · " + loaded.version.isolated()
                    else -> stringResource(R.string.downloading)
                },
                style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis,
                color = if (loaded.error != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Spacer(Modifier.width(8.dp))
        if (loaded.busy) CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.5.dp, color = MaterialTheme.colorScheme.secondary)
        else Switch(source.enabled, onToggle)
    }
}

@Composable
private fun AddByAddress(onDismiss: () -> Unit, onAdd: (String) -> Unit) {
    var url by rememberSaveable { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.add_by_address)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.add_by_address_text), style = MaterialTheme.typography.bodyMedium)
                Field(
                    url, { url = it; error = null }, stringResource(R.string.address), hint = "https://github.com/…",
                    keyboard = KeyboardType.Uri, error = error != null, supporting = error
                )
                Text(stringResource(R.string.source_risk), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = {
            TextButton({
                try {
                    onAdd(url.trim())
                    onDismiss()
                } catch (e: IllegalArgumentException) {
                    error = e.message
                }
            }, enabled = url.isNotBlank()) { Text(stringResource(R.string.add)) }
        },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.cancel)) } }
    )
}

@Composable
fun SourceScreen(id: String) {
    val ui = LocalUi.current
    val container = ui.container
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val sources by container.sources.flow.collectAsStateWithLifecycle()
    val catalog by container.catalog.flow.collectAsStateWithLifecycle()
    var removing by remember { mutableStateOf(false) }
    val loaded = sources.firstOrNull { it.source.id == id }
    if (loaded == null) {
        LaunchedEffect(Unit) { ui.back() }
        return
    }
    val source = loaded.source
    Scaffold(containerColor = MaterialTheme.colorScheme.background, topBar = {
        Bar(source.name, ui::back, source.url.removePrefix("https://")) {
            IconButton({ context.openWeb(source.url) }) { Icon(Icons.AutoMirrored.Rounded.OpenInNew, stringResource(R.string.open_browser)) }
        }
    }) { padding ->
        Column(
            Modifier.padding(padding).verticalScroll(rememberScrollState()).padding(16.dp).navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            loaded.error?.let { Notice(Icons.Rounded.Error, stringResource(R.string.source_problem), it, kind = NoticeKind.BAD) }
            Patch(padding = PaddingValues(vertical = 4.dp)) {
                SettingRow(
                    stringResource(R.string.version),
                    listOfNotNull(
                        loaded.version.isolated(),
                        source.updatedAt.takeIf { it > 0 }?.let { DateUtils.formatDateTime(context, it, DateUtils.FORMAT_SHOW_DATE) }
                    ).joinToString(" · ")
                )
                SwitchRow(stringResource(R.string.prerelease), source.prerelease, stringResource(R.string.prerelease_text)) {
                    container.sources.setPrerelease(id, it)
                    container.scope.launch { container.sources.refresh(id) }
                }
                SettingRow(
                    stringResource(if (source.publicKey != null) R.string.signed_source else R.string.unsigned_source),
                    stringResource(if (source.publicKey != null) R.string.signed_source_text else R.string.unsigned_source_text), Icons.Rounded.Security
                )
            }
            Button({
                scope.launch { if (!container.sources.refresh(id)) ui.say(context.getString(R.string.all_up_to_date)) }
            }, Modifier.fillMaxWidth(), enabled = !loaded.busy) {
                Text(stringResource(if (loaded.busy) R.string.downloading else R.string.check_updates))
            }

            val apps = remember(loaded.info) {
                loaded.info?.patches.orEmpty().flatMap { it.apps }.groupBy { it.packageName }
                    .map { (packageName, uses) -> Triple(packageName, uses.firstNotNullOfOrNull { it.name }, uses.size) }.sortedByDescending { it.third }
            }
            if (apps.isNotEmpty()) {
                SectionTitle(stringResource(R.string.supported_apps, apps.size))
                Patch(padding = PaddingValues(vertical = 6.dp)) {
                    apps.take(60).forEach { (packageName, name, count) ->
                        val listed = catalog.app(packageName)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Spacer(Modifier.width(16.dp))
                            AppIcon(packageName, listed?.name ?: name ?: packageName, listed?.icon, 34.dp)
                            SettingRow(
                                listed?.name ?: name ?: packageName.substringAfterLast('.'), pluralStringResource(R.plurals.patches, count, count),
                                onClick = { ui.openApp(packageName) }
                            )
                        }
                    }
                }
            }
            source.changelog?.takeIf { it.isNotBlank() }?.let {
                SectionTitle(stringResource(R.string.changelog))
                Patch { Text(plain(it), Modifier.fillMaxWidth(), style = MaterialTheme.typography.bodyMedium.foreign()) }
            }
            if (!source.official) OutlinedButton({ removing = true }, Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.remove_source), color = MaterialTheme.colorScheme.error)
            }
        }
    }
    if (removing) Confirm(
        stringResource(R.string.remove_source), stringResource(R.string.remove_source_text), stringResource(R.string.remove), { removing = false }, dangerous = true
    ) { container.sources.remove(id) }
}

/** Release notes without the marks of Markdown, which are noise on a phone. */
fun plain(markdown: String): String = markdown
    .replace(Regex("\\[([^\\]]*)]\\([^)]*\\)"), "$1")
    .replace(Regex("(?m)^#+\\s*"), "").replace(Regex("(?m)^\\s*[*-]\\s+"), "•  ")
    .replace("**", "").replace("`", "")
    .replace(Regex("\\(\\[?[0-9a-f]{7,40}]?\\)"), "").replace(Regex("\n{3,}"), "\n\n").trim()

@Composable
fun CatalogScreen() {
    val ui = LocalUi.current
    val container = ui.container
    val catalog by container.catalog.flow.collectAsStateWithLifecycle()
    val sources by container.sources.flow.collectAsStateWithLifecycle()
    var query by rememberSaveable { mutableStateOf("") }
    var adding by remember { mutableStateOf<CatalogSource?>(null) }
    val known = remember(sources) { sources.mapTo(HashSet()) { it.source.url.lowercase() } }
    // What a source is for says more than its name does
    val examples = remember(catalog) {
        catalog.sources.indices.associateWith { index ->
            catalog.apps.filter { app -> app.sources.any { it.source == index } }.map { it.name }
        }
    }
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background, topBar = { Bar(stringResource(R.string.discover), ui::back) }
    ) { padding ->
        LazyColumn(Modifier.padding(padding), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item("search") { SearchField(query, stringResource(R.string.search_sources)) { query = it } }
            item("about") {
                Text(stringResource(R.string.catalog_about), Modifier.padding(vertical = 4.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            val shown = catalog.sources.withIndex().filter { (index, source) ->
                val wanted = query.trim()
                wanted.isEmpty() || source.name.contains(wanted, true) || source.owner.contains(wanted, true) ||
                    examples.getValue(index).any { it.contains(wanted, true) }
            }.sortedByDescending { it.value.stars }
            items(shown, { it.value.url }) { (index, source) ->
                Patch(padding = PaddingValues(14.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        RemoteIcon(source.icon, source.title, 44.dp)
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(source.title, Modifier.weight(1f, false), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                if (source.official) Icon(Icons.Rounded.Verified, null, Modifier.padding(start = 4.dp).size(16.dp), tint = MaterialTheme.colorScheme.tertiary)
                            }
                            Text(
                                "★ ${source.stars} · " + pluralStringResource(R.plurals.patches, source.patches, source.patches),
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (source.url.lowercase() in known) GoodTag(stringResource(R.string.added), Icons.Rounded.Check)
                        else TextButton({ adding = source }) { Text(stringResource(R.string.add)) }
                    }
                    Text(
                        examples.getValue(index).take(6).joinToString(" · "), Modifier.padding(top = 6.dp),
                        style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
    adding?.let { source ->
        AddSourceDialog(source, { adding = null }) {
            val added = container.sources.add(source.url, source.title, source.icon)
            container.scope.launch { container.sources.refresh(added.id) }
        }
    }
}
