package io.github.davidggjg.patchwork.ui

import android.Manifest
import android.os.Build
import android.view.WindowManager
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Error
import androidx.compose.material.icons.rounded.InstallMobile
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.SaveAlt
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.davidggjg.patchwork.R
import io.github.davidggjg.patchwork.data.HistoryEntry
import io.github.davidggjg.patchwork.data.RunResult
import io.github.davidggjg.patchwork.engine.Stage
import io.github.davidggjg.patchwork.run.RunState

@Composable
fun RunScreen() {
    val ui = LocalUi.current
    val runner = ui.container.runner
    val run by runner.flow.collectAsStateWithLifecycle()
    val state = run
    if (state == null) {
        // The app was restarted since, so there is nothing to show
        LaunchedEffect(Unit) { ui.back() }
        return
    }

    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    LaunchedEffect(Unit) { if (Build.VERSION.SDK_INT >= 33) permission.launch(Manifest.permission.POST_NOTIFICATIONS) }

    val activity = LocalActivity.current
    if (state.isRunning) DisposableEffect(Unit) {
        activity?.window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose { activity?.window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = { Bar(state.plan.appName, ui::back, state.plan.apk.version) }
    ) { padding ->
        Column(
            Modifier.padding(padding).verticalScroll(rememberScrollState()).padding(16.dp).navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            val entry = state.finished
            when (entry?.result) {
                null -> Running(state) { runner.cancel() }
                RunResult.SUCCESS -> Succeeded(entry, state)
                RunResult.FAILED -> Failed(entry, state)
                RunResult.CANCELLED -> Empty(
                    Icons.Rounded.Stop, stringResource(R.string.run_cancelled), stringResource(R.string.run_cancelled_text)
                ) { Button({ runner.start(state.plan) }) { Text(stringResource(R.string.try_again)) } }
            }
            LogCard(state.log.joinToString("\n"), openAtFirst = false)
        }
    }
}

@Composable
private fun Running(state: RunState, onCancel: () -> Unit) {
    Patch(stitch = MaterialTheme.colorScheme.secondary, padding = PaddingValues(22.dp)) {
        Row(verticalAlignment = Alignment.Bottom) {
            Text("${(state.overall * 100).toInt()}%", Modifier.weight(1f), style = MaterialTheme.typography.displayMedium)
            if (state.maxMb > 0) Text(
                stringResource(R.string.memory, state.usedMb, state.maxMb), Modifier.padding(bottom = 8.dp),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        StitchProgress(state.overall, Modifier.padding(vertical = 6.dp))
        Text(
            state.detail ?: stringResource(state.stage.label()), style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis
        )
    }
    Patch {
        Stage.entries.forEach { stage ->
            Row(Modifier.padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                when {
                    stage < state.stage -> Icon(Icons.Rounded.CheckCircle, null, Modifier.size(22.dp), tint = MaterialTheme.colorScheme.tertiary)
                    stage == state.stage -> CircularProgressIndicator(Modifier.size(20.dp).padding(1.dp), strokeWidth = 2.5.dp, color = MaterialTheme.colorScheme.secondary)
                    else -> Icon(Icons.Rounded.RadioButtonUnchecked, null, Modifier.size(22.dp), tint = MaterialTheme.colorScheme.outlineVariant)
                }
                Spacer(Modifier.width(14.dp))
                Text(
                    stringResource(stage.label()), Modifier.weight(1f),
                    style = if (stage == state.stage) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyLarge,
                    color = if (stage > state.stage) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface
                )
                if (stage == Stage.PATCH && state.patchesTotal > 0) Text(
                    "${state.patchesDone}/${state.patchesTotal}", style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
    Text(
        stringResource(R.string.may_leave), Modifier.fillMaxWidth(), textAlign = TextAlign.Center,
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
    )
    OutlinedButton(onCancel, Modifier.fillMaxWidth()) { Text(stringResource(R.string.cancel)) }
}

private fun Stage.label() = when (this) {
    Stage.LOAD -> R.string.stage_load
    Stage.PREPARE -> R.string.stage_prepare
    Stage.PATCH -> R.string.stage_patch
    Stage.BUILD -> R.string.stage_build
    Stage.SIGN -> R.string.stage_sign
}

@Composable
private fun Succeeded(first: HistoryEntry, state: RunState) {
    val ui = LocalUi.current
    val container = ui.container
    val context = LocalContext.current
    val history by container.history.flow.collectAsStateWithLifecycle()
    // The history learns of the installation
    val entry = history.firstOrNull { it.id == first.id } ?: first
    val actions = rememberApkActions()
    val save = rememberSaver(actions, entry)
    Patch(stitch = MaterialTheme.colorScheme.secondary, padding = PaddingValues(24.dp)) {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            AppIcon(entry.packageName, entry.appName, size = 72.dp)
            Text(
                stringResource(R.string.run_done, entry.appName), Modifier.padding(top = 16.dp),
                style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center
            )
            Text(
                listOf(
                    pluralStringResource(R.plurals.patches, entry.patchCount, entry.patchCount),
                    context.size(entry.sizeBytes), stringResource(R.string.seconds, entry.tookMs / 1000)
                ).joinToString(" · "),
                Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            StitchProgress(1f, Modifier.padding(vertical = 12.dp), running = false)
            if (entry.installedAt > 0) Button({ if (!container.apks.launch(entry.outputPackage)) ui.say(context.getString(R.string.not_installed)) }, Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.open))
            } else Button({ actions.install(entry) }, Modifier.fillMaxWidth(), enabled = !actions.busy) {
                Icon(Icons.Rounded.InstallMobile, null, Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text(stringResource(if (actions.busy) R.string.installing else R.string.install))
            }
            ShareRow(entry, actions, save)
        }
    }
    val needsMicroG = remember(state.id) { state.plan.sources.any { source -> source.patches.any { "gmscore" in it.lowercase() || "microg" in it.lowercase() } } }
    if (needsMicroG && remember(entry.installedAt) { MICROG.none { container.apks.installed(it) != null } }) Notice(
        Icons.Rounded.Key, stringResource(R.string.microg_title), stringResource(R.string.microg_text),
        actions = { NoticeButton(stringResource(R.string.microg_get)) { context.openWeb("https://github.com/MorpheApp/MicroG-RE/releases/latest") } }
    )
}

/** MicroG RE goes by the name the patches look for, which its newer builds may not. */
private val MICROG = listOf("app.revanced.android.gms", "app.morphe.android.gms")

@Composable
fun ShareRow(entry: HistoryEntry, actions: ApkActions, save: () -> Unit) = Row(
    Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)
) {
    OutlinedButton({ actions.share(entry) }, Modifier.weight(1f), enabled = !actions.busy) {
        Icon(Icons.Rounded.Share, null, Modifier.size(18.dp))
        Spacer(Modifier.width(6.dp))
        Text(stringResource(R.string.share), maxLines = 1)
    }
    OutlinedButton(save, Modifier.weight(1f), enabled = !actions.busy) {
        Icon(Icons.Rounded.SaveAlt, null, Modifier.size(18.dp))
        Spacer(Modifier.width(6.dp))
        Text(stringResource(R.string.save), maxLines = 1)
    }
}

@Composable
private fun Failed(entry: HistoryEntry, state: RunState) {
    val ui = LocalUi.current
    val runner = ui.container.runner
    val failure = state.failedPatch
    Notice(
        Icons.Rounded.Error, stringResource(if (failure != null) R.string.patch_failed else R.string.run_failed),
        failure?.patch?.let { patchName(it, failure.source == null) } ?: entry.error, kind = NoticeKind.BAD
    )
    if (failure != null) {
        Text(
            stringResource(R.string.patch_failed_text), style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Button({ runner.start(state.plan.without(failure.patch.orEmpty(), failure.source)) }, Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.retry_without))
        }
    }
    OutlinedButton({ runner.start(state.plan) }, Modifier.fillMaxWidth()) { Text(stringResource(R.string.try_again)) }
}

@Composable
fun LogCard(text: String, openAtFirst: Boolean) {
    var open by rememberSaveable { mutableStateOf(openAtFirst) }
    val context = LocalContext.current
    Patch(Modifier.animateContentSize(), padding = PaddingValues(start = 16.dp, end = 8.dp, top = 6.dp, bottom = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.log), Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
            if (open) TextButton({ context.copyText(text) }) {
                Icon(Icons.Rounded.ContentCopy, null, Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.copy))
            }
            TextButton({ open = !open }) { Text(stringResource(if (open) R.string.hide else R.string.show)) }
        }
        // The engine writes in English
        if (open) CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            SelectionContainer { Text(text.takeLast(30_000), Modifier.fillMaxWidth().padding(end = 8.dp, bottom = 10.dp), style = Mono) }
        } else Spacer(Modifier.height(0.dp))
    }
}
