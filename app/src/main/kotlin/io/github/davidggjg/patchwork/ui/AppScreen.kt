@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package io.github.davidggjg.patchwork.ui

import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Verified
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import io.github.davidggjg.patchwork.R
import io.github.davidggjg.patchwork.apk.ApkFile
import io.github.davidggjg.patchwork.apk.InstalledApp
import io.github.davidggjg.patchwork.data.AppPlan
import io.github.davidggjg.patchwork.data.AppSetup
import io.github.davidggjg.patchwork.data.CatalogSource
import io.github.davidggjg.patchwork.data.PlannedPatch
import io.github.davidggjg.patchwork.data.PlannedSource
import io.github.davidggjg.patchwork.engine.IconChoice
import io.github.davidggjg.patchwork.run.RunPlan
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** A ranked source of the catalog that is not among those of the user yet. */
private class Suggestion(val source: CatalogSource, val patches: Int, val isBest: Boolean)

/** What there is to patch, and whether it can be. */
private sealed interface Input {
    data class Ready(val apk: ApkFile, val supported: Boolean) : Input

    /** @param genuine False when the source knows the app with another signature, as with builds of F-Droid. */
    data class Installed(val app: InstalledApp, val genuine: Boolean) : Input
    data class Missing(val version: String?) : Input
}

@Composable
fun AppScreen(packageName: String) {
    val ui = LocalUi.current
    val container = ui.container
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val setups by container.setups.flow.collectAsStateWithLifecycle()
    val sources by container.sources.flow.collectAsStateWithLifecycle()
    val catalog by container.catalog.flow.collectAsStateWithLifecycle()
    val library by container.popups.flow.collectAsStateWithLifecycle()
    val chosen by container.chosen.collectAsStateWithLifecycle()
    val onDevice by container.directory.installedApps.collectAsStateWithLifecycle()
    val apps by container.directory.apps.collectAsStateWithLifecycle()
    val setup = setups[packageName] ?: AppSetup()

    val learned by container.learner.flow.collectAsStateWithLifecycle()
    val learning = learned[packageName]

    val plan by produceState<AppPlan?>(null, setup, sources, catalog, learning?.report) {
        value = withContext(Dispatchers.Default) { container.plan(packageName, setup) }
    }
    val device by produceState<Pair<InstalledApp, Boolean>?>(null, packageName, onDevice) {
        value = withContext(Dispatchers.IO) { container.apks.installed(packageName)?.let { it to container.isPatched(it) } }
    }
    LaunchedEffect(packageName) {
        withContext(Dispatchers.IO) { container.learner.recall(packageName) }
        if (packageName !in container.chosen.value) container.apks.original(packageName)?.let(container::choose)
    }

    val listed = apps?.firstOrNull { it.packageName == packageName }
    val apk = chosen[packageName]
    val name = listed?.name ?: device?.first?.label ?: apk?.label ?: plan?.name ?: packageName
    // Nobody made patches for it, or some were made of it before and this is another version
    val isAlone = plan?.isKnown == false && catalog.apps.isNotEmpty() && catalog.app(packageName) == null && catalog.isListed(packageName)
    val wasLearned = learning?.report != null || setup.made.isNotEmpty()
    LaunchedEffect(apk, isAlone, wasLearned) {
        if (apk != null && (isAlone || wasLearned)) container.learner.learn(apk)
    }
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var warnVersion by remember { mutableStateOf<ApkFile?>(null) }
    var warnNoPopup by remember { mutableStateOf<ApkFile?>(null) }

    val current = plan
    val untouched = device?.takeIf { (_, patched) -> !patched }?.first
    val input: Input? = current?.let {
        when {
            apk != null && it.supports(apk.version) -> Input.Ready(apk, true)
            untouched != null && it.supports(untouched.version) -> Input.Installed(untouched, isGenuine(untouched, it))
            apk != null -> Input.Ready(apk, false)
            else -> Input.Missing(it.recommendedVersion)
        }
    }

    fun begin(file: ApkFile, withoutPopups: Boolean = false) {
        val now = plan ?: return
        // What was made for one version may be somewhere else in the next
        if (now.made.any { it.selected } && !container.learner.knows(file)) {
            container.learner.learn(file)
            return ui.say(context.getString(R.string.learn_first))
        }
        if (container.runner.flow.value?.isRunning == true) {
            ui.say(context.getString(R.string.one_at_a_time))
        } else {
            val run = RunPlan(file, name, setup, now, container.popupsFor(setup))
            if (run.isEmpty) return ui.say(context.getString(R.string.nothing_chosen))
            // Making a popup does not put it into an app by itself, and nothing said so. Ask once,
            // rather than letting the run succeed and the popup simply never appear.
            if (!withoutPopups && run.popups.isEmpty() && library.popups.isNotEmpty()) {
                warnNoPopup = file
                return
            }
            container.runner.start(run)
        }
        ui.go("run")
    }

    fun get(version: String?) =
        ui.go("get/${Uri.encode(packageName)}" + version?.let { "?version=${Uri.encode(it)}" }.orEmpty())

    fun takeInstalled(then: (ApkFile) -> Unit = {}) = scope.launch {
        busy = true
        try {
            container.apks.takeInstalled(packageName).also(container::choose).let(then)
        } catch (e: PackageManager.NameNotFoundException) {
            ui.say(context.getString(R.string.not_installed))
        } catch (e: java.io.IOException) {
            ui.say(e.message ?: e.toString())
        } finally {
            busy = false
        }
    }

    val pickFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            busy = true
            try {
                val file = container.apks.takeDocument(uri)
                container.choose(file)
                if (file.packageName != packageName) {
                    ui.say(context.getString(R.string.other_app_file, file.label))
                    ui.openApp(file.packageName)
                }
            } catch (e: Exception) {
                ui.say(e.message ?: e.toString())
            } finally {
                busy = false
            }
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            Bar(name, ui::back, packageName) {
                AppMenu(
                    hasOriginal = apk != null, isInstalled = device != null,
                    onFile = { pickFile.launch(arrayOf("*/*")) },
                    onInstalled = { takeInstalled() },
                    onForget = {
                        container.apks.forgetOriginal(packageName)
                        container.chosen.value -= packageName
                    },
                    onReset = { container.setups.update { it - packageName } }
                )
            }
        },
        bottomBar = {
            if (current != null) Surface(color = MaterialTheme.colorScheme.surfaceContainer, shadowElevation = 6.dp) {
                Row(
                    Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        val patches = current.patchCount
                        Text(pluralStringResource(R.plurals.patches, patches, patches), style = MaterialTheme.typography.titleSmall)
                        val popups = container.popupsFor(setup).size
                        Text(
                            pluralStringResource(R.plurals.popups, popups, popups),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Button(
                        onClick = {
                            when (input) {
                                is Input.Ready -> if (input.supported) begin(input.apk) else warnVersion = input.apk
                                is Input.Installed -> takeInstalled(::begin)
                                is Input.Missing -> get(input.version)
                                null -> {}
                            }
                        },
                        enabled = !busy && input != null,
                        contentPadding = PaddingValues(horizontal = 24.dp, vertical = 14.dp)
                    ) {
                        if (busy) {
                            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(8.dp))
                        }
                        Text(
                            if (input is Input.Missing) stringResource(R.string.get_apk) else stringResource(R.string.patch_it),
                            maxLines = 1
                        )
                    }
                }
            }
        }
    ) { padding ->
        Column(Modifier.padding(padding)) {
            PrimaryTabRow(tab, containerColor = MaterialTheme.colorScheme.background) {
                Tab(tab == 0, { tab = 0 }, text = { Text(stringResource(R.string.overview)) })
                Tab(tab == 1, { tab = 1 }, text = {
                    Text(stringResource(R.string.patches_tab, current?.patchCount ?: 0))
                })
            }
            if (current == null) Loading()
            else if (tab == 0) {
                val suggestions = remember(catalog, sources, packageName) {
                    val known = sources.mapTo(HashSet()) { it.source.url.lowercase() }
                    catalog.app(packageName)?.sources.orEmpty().mapIndexedNotNull { index, ranked ->
                        catalog.sources[ranked.source].takeIf { it.url.lowercase() !in known }
                            ?.let { Suggestion(it, ranked.patches, index == 0) }
                    }
                }
                Overview(packageName, name, listed?.icon, current, setup, device, input, suggestions, library.popups.isNotEmpty(), ::get) {
                    if (catalog.isListed(packageName)) LearnCard(
                        learning, current,
                        onLearn = when (input) {
                            is Input.Ready -> ({ container.learner.learn(input.apk) })
                            is Input.Installed -> ({ takeInstalled(container.learner::learn) })
                            else -> null
                        }
                    ) { tab = 1 }
                }
            } else Patches(packageName, current, setup)
        }
    }

    warnVersion?.let { file ->
        AlertDialog(
            onDismissRequest = { warnVersion = null },
            title = { Text(stringResource(R.string.version_mismatch)) },
            text = { Text(stringResource(R.string.version_mismatch_text, file.version, current?.recommendedVersion.orEmpty())) },
            confirmButton = {
                TextButton({ warnVersion = null; get(current?.recommendedVersion) }) { Text(stringResource(R.string.get_right_version)) }
            },
            dismissButton = { TextButton({ warnVersion = null; begin(file) }) { Text(stringResource(R.string.patch_anyway)) } }
        )
    }

    warnNoPopup?.let { file ->
        AlertDialog(
            onDismissRequest = { warnNoPopup = null },
            title = { Text(stringResource(R.string.no_popup_chosen)) },
            text = { Text(stringResource(R.string.no_popup_chosen_text)) },
            confirmButton = {
                TextButton({ warnNoPopup = null }) { Text(stringResource(R.string.choose_popup)) }
            },
            dismissButton = { TextButton({ warnNoPopup = null; begin(file, withoutPopups = true) }) { Text(stringResource(R.string.patch_anyway)) } }
        )
    }
}

private fun isGenuine(app: InstalledApp, plan: AppPlan) =
    plan.signatures.isEmpty() || app.certificates.any { own -> plan.signatures.any { it.equals(own, true) } }

@Composable
private fun AppMenu(
    hasOriginal: Boolean, isInstalled: Boolean,
    onFile: () -> Unit, onInstalled: () -> Unit, onForget: () -> Unit, onReset: () -> Unit
) {
    var open by remember { mutableStateOf(false) }
    IconButton({ open = true }) { Icon(Icons.Rounded.MoreVert, stringResource(R.string.more)) }
    DropdownMenu(open, { open = false }) {
        @Composable
        fun item(text: Int, action: () -> Unit) = DropdownMenuItem({ Text(stringResource(text)) }, { open = false; action() })
        item(R.string.choose_file, onFile)
        if (isInstalled) item(R.string.use_installed, onInstalled)
        if (hasOriginal) item(R.string.forget_apk, onForget)
        item(R.string.reset_choices, onReset)
    }
}

@Composable
private fun Overview(
    packageName: String, name: String, icon: String?, plan: AppPlan, setup: AppSetup,
    device: Pair<InstalledApp, Boolean>?, input: Input?, suggestions: List<Suggestion>, hasPopups: Boolean, get: (String?) -> Unit,
    learn: @Composable () -> Unit
) {
    val ui = LocalUi.current
    val container = ui.container
    val scope = rememberCoroutineScope()
    val library by container.popups.flow.collectAsStateWithLifecycle()
    var adding by remember { mutableStateOf<Suggestion?>(null) }

    fun add(suggestion: Suggestion) {
        val source = container.sources.add(suggestion.source.url, suggestion.source.title, suggestion.source.icon)
        // The best one is used on its own accord. Any other was asked for next to what is used now
        if (!suggestion.isBest || setup.sources != null) container.editSetup(packageName) { old ->
            old.copy(sources = plan.sources.filter { it.active }.mapTo(LinkedHashSet()) { it.loaded.source.id } + source.id)
        }
        container.scope.launch { container.sources.refresh(source.id) }
    }

    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item("header") {
            Patch(stitch = plan.color?.let { Color(0xFF000000 or it.toLong()) }?.takeIf { it != Color.Black } ?: MaterialTheme.colorScheme.secondary, padding = PaddingValues(18.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    AppIcon(packageName, name, icon, 60.dp)
                    Spacer(Modifier.width(16.dp))
                    Column(Modifier.weight(1f)) {
                        Text(name, style = MaterialTheme.typography.headlineSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Spacer(Modifier.height(4.dp))
                        when {
                            device == null -> Tag(stringResource(R.string.not_installed))
                            device.second -> GoodTag(stringResource(R.string.patched_version, device.first.version), Icons.Rounded.CheckCircle)
                            else -> Tag(stringResource(R.string.installed_version, device.first.version))
                        }
                    }
                }
            }
        }
        item("input") { InputCard(input, plan, get) }
        // Ours has another signature than what is there, and Android updates an app only with its own
        if (device != null && !device.second) item("place") { PlaceCard(packageName, setup) }

        val best = suggestions.firstOrNull { it.isBest }
        if (best != null) item("best") {
            Patch(color = MaterialTheme.colorScheme.secondaryContainer, stitch = MaterialTheme.colorScheme.secondary, padding = PaddingValues(18.dp)) {
                val ink = MaterialTheme.colorScheme.onSecondaryContainer
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RemoteIcon(best.source.icon, best.source.title, 44.dp)
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.best_source), style = MaterialTheme.typography.labelMedium, color = ink)
                        Text(best.source.title, style = MaterialTheme.typography.titleMedium, color = ink)
                        Text(facts(best), style = MaterialTheme.typography.bodySmall, color = ink)
                    }
                }
                Button({ adding = best }, Modifier.fillMaxWidth().padding(top = 12.dp)) {
                    Icon(Icons.Rounded.Add, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.add_source))
                }
            }
        }

        // First where there is nothing else, and an extra next to patches of someone who knows the app
        val isOnlyWay = !plan.isKnown && suggestions.isEmpty()
        if (isOnlyWay) item("learn") { learn() }

        if (plan.sources.isNotEmpty() || suggestions.any { !it.isBest }) item("sources") { SectionTitle(stringResource(R.string.sources_title)) }
        // Sources that only have patches for any app are of no interest next to ones made for this app
        val own = plan.sources.filter { it.own.isNotEmpty() || it.active }.ifEmpty { plan.sources }
        items(own, { it.loaded.source.id }) { source -> SourceChoice(packageName, plan, source) }
        if (plan.sources.count { it.active } > 1) item("mixed") {
            Notice(Icons.Rounded.Extension, stringResource(R.string.mixed_sources), stringResource(R.string.mixed_sources_text))
        }
        items(suggestions.filter { !it.isBest }, { it.source.url }) { suggestion ->
            Patch(color = Color.Transparent, stitch = MaterialTheme.colorScheme.outlineVariant, padding = PaddingValues(14.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RemoteIcon(suggestion.source.icon, suggestion.source.title, 38.dp)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(suggestion.source.title, style = MaterialTheme.typography.titleSmall)
                        Text(facts(suggestion), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    TextButton({ adding = suggestion }) { Text(stringResource(R.string.add)) }
                }
            }
        }

        if (!isOnlyWay) item("learn") { learn() }

        item("popups") {
            SectionTitle(stringResource(R.string.tab_popups)) {
                TextButton({ ui.go("popups") }) { Text(stringResource(if (hasPopups) R.string.edit else R.string.create)) }
            }
        }
        if (!hasPopups) item("no-popups") {
            Text(
                stringResource(R.string.no_popups_for_app), style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        } else item("popup-list") {
            Patch(padding = PaddingValues(0.dp)) {
                library.popups.forEach { saved ->
                    val id = saved.popup.id
                    // Nothing to decide here, and a switch that cannot be moved looks like one that is off
                    if (saved.everywhere) SettingRow(saved.title(), stringResource(R.string.in_every_app)) {
                        Icon(Icons.Rounded.CheckCircle, stringResource(R.string.chosen), tint = MaterialTheme.colorScheme.tertiary)
                    } else SwitchRow(saved.title(), id in setup.popups) { on -> container.editSetup(packageName) { it.copy(popups = if (on) it.popups + id else it.popups - id) } }
                }
            }
        }

        item("icon") {
            SectionTitle(stringResource(R.string.icon_and_name))
            IconCard(packageName, name, icon, plan, setup)
        }
        item("label") {
            // The text lives here while it is typed, as the store answers a moment later
            var label by remember(packageName) { mutableStateOf(setup.label) }
            Field(label, {
                label = it
                container.editSetup(packageName) { old -> old.copy(label = it) }
            }, stringResource(R.string.app_label_hint), hint = name)
        }
    }

    adding?.let { suggestion ->
        AddSourceDialog(suggestion.source, { adding = null }) {
            scope.launch { add(suggestion) }
        }
    }
}

/** Whether the app that is there stays, now that a patched one cannot go over it. */
@Composable
private fun PlaceCard(packageName: String, setup: AppSetup) = Patch {
    val container = LocalUi.current.container
    Text(stringResource(R.string.place_title), style = MaterialTheme.typography.titleMedium)
    Spacer(Modifier.height(10.dp))
    Choice(listOf(true, false), setup.keepInstalled, { if (it) R.string.place_next else R.string.place_instead }) { keep ->
        container.editSetup(packageName) { it.copy(keepInstalled = keep) }
    }
    Text(
        stringResource(if (setup.keepInstalled) R.string.place_next_text else R.string.place_instead_text), Modifier.padding(top = 8.dp),
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
    )
}

@Composable
private fun IconCard(packageName: String, name: String, icon: String?, plan: AppPlan, setup: AppSetup) = Patch {
    val ui = LocalUi.current
    val container = ui.container
    val scope = rememberCoroutineScope()
    val choice = plan.iconFor(setup)
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) scope.launch {
            try {
                val file = container.backups.keepIcon(uri, packageName)
                container.editSetup(packageName) { it.copy(icon = IconChoice.CUSTOM, iconFile = file) }
            } catch (e: java.io.IOException) {
                ui.say(e.message ?: e.toString())
            }
        }
    }
    fun choosePicture() = pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))

    Row(verticalAlignment = Alignment.CenterVertically) {
        when (choice) {
            // As a launcher would cut it
            IconChoice.CUSTOM -> AsyncImage(File(setup.iconFile), null, Modifier.size(56.dp).clip(RoundedCornerShape(16.dp)).scale(1.5f))
            IconChoice.ORIGINAL -> AppIcon(packageName, name, icon, 56.dp)
            IconChoice.PATCHES -> Icon(Icons.Rounded.Extension, null, Modifier.size(56.dp).padding(10.dp), tint = MaterialTheme.colorScheme.secondary)
        }
        Spacer(Modifier.width(14.dp))
        Text(
            stringResource(
                when (choice) {
                    IconChoice.ORIGINAL -> R.string.icon_original_text
                    IconChoice.CUSTOM -> R.string.icon_custom_text
                    IconChoice.PATCHES -> R.string.icon_patches_text
                }
            ),
            Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
    Spacer(Modifier.height(12.dp))
    Choice(IconChoice.entries, choice, {
        when (it) {
            IconChoice.ORIGINAL -> R.string.icon_original
            IconChoice.CUSTOM -> R.string.icon_custom
            IconChoice.PATCHES -> R.string.icon_patches
        }
    }) { wanted ->
        if (wanted == IconChoice.CUSTOM && setup.iconFile.isEmpty()) choosePicture()
        else container.editSetup(packageName) { it.copy(icon = wanted) }
    }
    if (choice == IconChoice.CUSTOM) TextButton({ choosePicture() }) {
        Icon(Icons.Rounded.Image, null, Modifier.size(18.dp))
        Spacer(Modifier.width(6.dp))
        Text(stringResource(R.string.change_image))
    }
}

@Composable
private fun facts(suggestion: Suggestion) =
    pluralStringResource(R.plurals.patches, suggestion.patches, suggestion.patches) + " · ★ " + suggestion.source.stars

@Composable
fun AddSourceDialog(source: CatalogSource, onDismiss: () -> Unit, onAdd: () -> Unit) = Confirm(
    title = stringResource(R.string.add_source_question, source.title),
    text = stringResource(R.string.add_source_warning, source.url.removePrefix("https://")),
    confirm = stringResource(R.string.add), onDismiss = onDismiss, onConfirm = onAdd
)

@Composable
private fun InputCard(input: Input?, plan: AppPlan, get: (String?) -> Unit) = Patch {
    val (icon, title, text) = when (input) {
        is Input.Ready ->
            if (input.supported) Triple(Icons.Rounded.CheckCircle, stringResource(R.string.apk_ready, input.apk.version), stringResource(R.string.apk_ready_text))
            else Triple(Icons.Rounded.Warning, stringResource(R.string.apk_wrong, input.apk.version), stringResource(R.string.apk_wrong_text, plan.recommendedVersion.orEmpty()))
        is Input.Installed -> Triple(Icons.Rounded.PhoneAndroid, stringResource(R.string.installed_fits, input.app.version), stringResource(if (input.genuine) R.string.installed_fits_text else R.string.installed_other_text))
        is Input.Missing -> Triple(
            Icons.Rounded.CloudDownload,
            input.version?.let { stringResource(R.string.apk_needed, it) } ?: stringResource(R.string.apk_needed_any),
            stringResource(R.string.apk_needed_text)
        )
        null -> Triple(Icons.Rounded.CloudDownload, "", "")
    }
    Row {
        val good = input is Input.Installed || (input as? Input.Ready)?.supported == true
        Icon(icon, null, Modifier.size(24.dp), tint = if (good) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.secondary)
        Spacer(Modifier.width(12.dp))
        Column {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    if (plan.versions.isNotEmpty()) {
        HorizontalDivider(Modifier.padding(vertical = 12.dp), color = MaterialTheme.colorScheme.outlineVariant)
        Text(stringResource(R.string.supported_versions), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            plan.versions.take(5).forEachIndexed { index, choice ->
                AssistChip(
                    onClick = { get(choice.version) },
                    label = { Text(if (choice.isFull) choice.version else "${choice.version} (${choice.supported}/${choice.total})") },
                    leadingIcon = if (index == 0) ({ Icon(Icons.Rounded.Star, stringResource(R.string.recommended), Modifier.size(16.dp), tint = MaterialTheme.colorScheme.secondary) }) else null
                )
            }
        }
    } else if (input !is Input.Missing) TextButton({ get(null) }) { Text(stringResource(R.string.get_other_version)) }
}

@Composable
private fun SourceChoice(packageName: String, plan: AppPlan, planned: PlannedSource) {
    val container = LocalUi.current.container
    val source = planned.loaded.source
    val toggle = { on: Boolean ->
        container.editSetup(packageName) { old ->
            val active = plan.sources.filter { it.active }.mapTo(LinkedHashSet()) { it.loaded.source.id }
            old.copy(sources = if (on) active + source.id else active - source.id)
        }
    }
    Patch(
        Modifier.toggleable(planned.active, role = Role.Checkbox, onValueChange = toggle),
        stitch = if (planned.active) MaterialTheme.colorScheme.secondary else null, padding = PaddingValues(14.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            RemoteIcon(source.icon, source.name, 38.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(source.name, Modifier.weight(1f, false), style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (source.official) Icon(Icons.Rounded.Verified, null, Modifier.padding(start = 4.dp).size(15.dp), tint = MaterialTheme.colorScheme.tertiary)
                    if (planned.recommended) {
                        Spacer(Modifier.width(6.dp))
                        ThreadTag(stringResource(R.string.recommended))
                    }
                }
                Text(
                    pluralStringResource(R.plurals.patches, planned.patches.size, planned.patches.size) + " · " + planned.loaded.version.isolated(),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Checkbox(planned.active, null)
        }
    }
}

@Composable
private fun Patches(packageName: String, plan: AppPlan, setup: AppSetup) {
    val container = LocalUi.current.container
    var query by rememberSaveable { mutableStateOf("") }
    var showUniversal by rememberSaveable { mutableStateOf(false) }
    var showSwitches by rememberSaveable { mutableStateOf(false) }
    var editing by remember { mutableStateOf<PlannedPatch?>(null) }
    val active = plan.sources.filter { it.active }

    fun set(patches: List<PlannedPatch>, on: Boolean?) = container.editSetup(packageName) { old ->
        patches.groupBy { it.sourceId }.entries.fold(old) { setup, (source, list) ->
            val changed = setup.patches[source].orEmpty().toMutableMap()
            list.forEach { if (on == null) changed.remove(it.key) else if (!it.info.required) changed[it.key] = on }
            setup.copy(patches = setup.patches + (source to changed))
        }
    }

    val words = translations()
    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (active.isEmpty() && plan.made.isEmpty()) {
            item("empty") { Empty(Icons.Rounded.Extension, stringResource(R.string.no_patches), stringResource(R.string.no_patches_text)) }
            return@LazyColumn
        }
        item("search") { SearchField(query, stringResource(R.string.search_patches)) { query = it } }
        val wanted = query.trim()
        fun List<PlannedPatch>.found() = filter {
            wanted.isEmpty() || listOf(it.info.name, it.info.description, words.of(it.info.name), words.of(it.info.description)).any { text -> text?.contains(wanted, true) == true }
        }

        madeRows(plan.made, wanted, showSwitches, { showSwitches = !showSwitches }) { changes ->
            container.editSetup(packageName) { old -> old.copy(made = changes?.let { old.made + it } ?: emptyMap()) }
        }
        active.forEach { source ->
            val own = source.own.found()
            if (own.isNotEmpty()) {
                item("title-${source.loaded.source.id}") {
                    SourceTitle(source, { set(source.own, null) }, { set(own, true) }, { set(own, false) })
                }
                patchRows(own, setup, { patch, on -> set(listOf(patch), on) }) { editing = it }
            }
        }
        val universal = active.flatMap { it.universal }.found()
        if (universal.isNotEmpty()) {
            item("universal") {
                SectionTitle(stringResource(R.string.universal_patches)) {
                    TextButton({ showUniversal = !showUniversal }) {
                        Text(stringResource(if (showUniversal) R.string.hide else R.string.show_n, universal.size))
                    }
                }
                Text(stringResource(R.string.universal_patches_text), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (showUniversal || wanted.isNotEmpty() || active.all { it.own.isEmpty() }) {
                patchRows(universal, setup, { patch, on -> set(listOf(patch), on) }) { editing = it }
            }
        }
    }

    editing?.let { patch ->
        OptionsSheet(
            patch, setup.options[patch.sourceId]?.get(patch.key).orEmpty(), { editing = null }
        ) { values ->
            container.editSetup(packageName) { old ->
                val source = old.options[patch.sourceId].orEmpty()
                old.copy(options = old.options + (patch.sourceId to (if (values.isEmpty()) source - patch.key else source + (patch.key to values))))
            }
        }
    }
}

private fun LazyListScope.patchRows(
    patches: List<PlannedPatch>, setup: AppSetup, onToggle: (PlannedPatch, Boolean) -> Unit, onOptions: (PlannedPatch) -> Unit
) = items(patches, { "${it.sourceId}/${it.key}" }) { patch ->
    val changed = setup.options[patch.sourceId]?.get(patch.key).orEmpty().isNotEmpty()
    var expanded by rememberSaveable { mutableStateOf(false) }
    val words = translations()
    val name = remember(words, patch.info) { words.of(patch.info.name) }
    val description = remember(words, patch.info) { words.of(patch.info.description) ?: patch.info.description }
    Patch(padding = PaddingValues(start = 16.dp, end = 12.dp, top = 10.dp, bottom = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).clickable { expanded = !expanded }) {
                Text(name ?: patch.info.name, style = MaterialTheme.typography.titleSmall)
                description?.let {
                    Text(
                        it, style = MaterialTheme.typography.bodySmall.foreign(), color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = if (expanded) Int.MAX_VALUE else 2, overflow = TextOverflow.Ellipsis
                    )
                }
                // What the source itself calls it, to look it up or to ask about it
                if (expanded && name != null) Text(
                    patch.info.name, Modifier.padding(top = 4.dp), style = MaterialTheme.typography.labelSmall.foreign(), color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (patch.info.options.isNotEmpty()) IconButton({ onOptions(patch) }, enabled = patch.selected) {
                Icon(
                    Icons.Rounded.Tune, stringResource(R.string.options),
                    tint = if (changed && patch.selected) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(Modifier.width(8.dp))
            Switch(patch.selected, { onToggle(patch, it) }, enabled = !patch.info.required)
        }
        AnimatedVisibility(expanded && patch.info.category != null) { Tag(patch.info.category.orEmpty()) }
    }
}

@Composable
private fun SourceTitle(source: PlannedSource, onDefaults: () -> Unit, onAll: () -> Unit, onNone: () -> Unit) {
    SelectTitle(source.loaded.source.name, "${source.own.count { it.selected }}/${source.own.size}", onDefaults, onAll, onNone)
}

@Composable
fun SelectTitle(title: String, count: String, onDefaults: () -> Unit, onAll: () -> Unit, onNone: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    SectionTitle(title) {
        Text(
            count, style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        TextButton({ open = true }) {
            Text(stringResource(R.string.select))
            DropdownMenu(open, { open = false }) {
                DropdownMenuItem({ Text(stringResource(R.string.select_defaults)) }, { open = false; onDefaults() })
                DropdownMenuItem({ Text(stringResource(R.string.select_all)) }, { open = false; onAll() })
                DropdownMenuItem({ Text(stringResource(R.string.select_none)) }, { open = false; onNone() })
            }
        }
    }
}
