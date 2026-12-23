package io.github.davidggjg.patchwork.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChatBubble
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.davidggjg.patchwork.R
import io.github.davidggjg.patchwork.data.CatalogSource
import kotlinx.coroutines.launch

/** What the app does, and the best sources for the apps that are on the phone already. */
@Composable
fun WelcomeScreen() {
    val ui = LocalUi.current
    val container = ui.container
    val scope = rememberCoroutineScope()
    val pager = rememberPagerState { 3 }
    val catalog by container.catalog.flow.collectAsStateWithLifecycle()
    val sources by container.sources.flow.collectAsStateWithLifecycle()
    val installed by container.directory.installedApps.collectAsStateWithLifecycle()

    // For every installed app the source ranked first, by how many of the apps it is the best for
    val suggested: List<Pair<CatalogSource, List<String>>> = remember(catalog, installed) {
        val known = sources.mapTo(HashSet()) { it.source.url.lowercase() }
        installed.orEmpty().mapNotNull { app ->
            catalog.app(app.packageName)?.let { entry -> entry.sources.firstOrNull()?.let { catalog.sources[it.source] to entry.name } }
        }.groupBy({ it.first }, { it.second }).toList().filter { it.first.url.lowercase() !in known }.sortedByDescending { it.second.size }
    }
    var left by rememberSaveable { mutableStateOf(emptyList<String>()) }

    fun finish() {
        val chosen = suggested.map { it.first }.filter { it.url !in left }
        chosen.forEach { container.sources.add(it.url, it.title, it.icon) }
        container.scope.launch { container.sources.refresh(onlyMissing = true) }
        container.settings.update { it.copy(onboarded = true) }
        ui.nav.navigate("home") { popUpTo("welcome") { inclusive = true } }
    }

    Column(Modifier.fillMaxSize().systemBarsPadding().padding(bottom = 16.dp)) {
        HorizontalPager(pager, Modifier.weight(1f)) { page ->
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally
            ) {
                when (page) {
                    0 -> {
                        Image(painterResource(R.drawable.ic_mark), null, Modifier.size(210.dp))
                        Title(stringResource(R.string.welcome_title), stringResource(R.string.welcome_text))
                    }
                    1 -> {
                        Title(stringResource(R.string.how_title), stringResource(R.string.how_text))
                        Spacer(Modifier.height(20.dp))
                        Point(Icons.Rounded.Extension, stringResource(R.string.point_sources), stringResource(R.string.point_sources_text))
                        Point(Icons.Rounded.CloudDownload, stringResource(R.string.point_versions), stringResource(R.string.point_versions_text))
                        Point(Icons.Rounded.ChatBubble, stringResource(R.string.point_popups), stringResource(R.string.point_popups_text))
                        Point(Icons.Rounded.Key, stringResource(R.string.point_signature), stringResource(R.string.point_signature_text))
                    }
                    2 -> {
                        Title(
                            stringResource(R.string.pick_title),
                            stringResource(if (installed != null && suggested.isEmpty()) R.string.pick_none_text else R.string.pick_text)
                        )
                        Spacer(Modifier.height(16.dp))
                        if (installed == null) Loading()
                        suggested.forEach { (source, apps) ->
                            val on = source.url !in left
                            Patch(
                                Modifier.padding(vertical = 4.dp), onClick = { left = if (on) left + source.url else left - source.url },
                                stitch = if (on) MaterialTheme.colorScheme.secondary else null, padding = PaddingValues(14.dp)
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    RemoteIcon(source.icon, source.title, 40.dp)
                                    Spacer(Modifier.width(12.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text(source.title, style = MaterialTheme.typography.titleSmall)
                                        Text(
                                            apps.joinToString(" · "), style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    Checkbox(on, null)
                                }
                            }
                        }
                        if (suggested.isNotEmpty()) Text(
                            stringResource(R.string.source_risk), Modifier.padding(top = 12.dp), style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center
                        )
                    }
                }
            }
        }
        StitchProgress((pager.currentPage + 1) / 3f, Modifier.padding(horizontal = 24.dp))
        Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (pager.currentPage < 2) TextButton({ scope.launch { pager.animateScrollToPage(2) } }) { Text(stringResource(R.string.skip)) }
            Spacer(Modifier.weight(1f))
            Button(
                { if (pager.currentPage < 2) scope.launch { pager.animateScrollToPage(pager.currentPage + 1) } else finish() },
                contentPadding = PaddingValues(horizontal = 32.dp, vertical = 14.dp)
            ) { Text(stringResource(if (pager.currentPage < 2) R.string.next else R.string.start)) }
        }
    }
}

@Composable
private fun Title(title: String, text: String) {
    Text(title, style = MaterialTheme.typography.headlineLarge, textAlign = TextAlign.Center)
    Text(
        text, Modifier.padding(top = 10.dp), style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
}

@Composable
private fun Point(icon: ImageVector, title: String, text: String) = Row(Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
    Icon(icon, null, Modifier.size(26.dp), tint = MaterialTheme.colorScheme.secondary)
    Spacer(Modifier.width(16.dp))
    Column {
        Text(title, style = MaterialTheme.typography.titleMedium)
        Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
