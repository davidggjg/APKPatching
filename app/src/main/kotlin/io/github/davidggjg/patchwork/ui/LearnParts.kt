package io.github.davidggjg.patchwork.ui

import android.net.Uri
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.davidggjg.patchwork.R
import io.github.davidggjg.patchwork.data.AppPlan
import io.github.davidggjg.patchwork.data.Learning
import io.github.davidggjg.patchwork.data.PlannedMade
import io.github.davidggjg.patchwork.engine.MadeKind
import java.text.NumberFormat

/**
 * How far the app got with learning another one, and what came of it.
 *
 * @param onLearn Null as long as there is no APK to read.
 */
@Composable
fun LearnCard(learning: Learning?, plan: AppPlan, onLearn: (() -> Unit)?, onOpen: () -> Unit) {
    val report = learning?.report
    val number = NumberFormat.getIntegerInstance()
    when {
        learning?.progress != null -> LearnState(Icons.Rounded.AutoFixHigh, stringResource(R.string.learning_title), stringResource(R.string.learning_text, number.format(learning.classes))) {
            StitchProgress(learning.progress, Modifier.padding(top = 10.dp))
        }
        learning?.error != null -> LearnState(Icons.Rounded.Warning, stringResource(R.string.learn_failed), learning.error, MaterialTheme.colorScheme.error) {
            if (onLearn != null) TextButton(onLearn) { Text(stringResource(R.string.try_again)) }
        }
        report != null -> LearnState(
            Icons.Rounded.CheckCircle, stringResource(R.string.learned_title),
            if (plan.made.isEmpty()) stringResource(R.string.learned_nothing) else stringResource(
                R.string.learned_text, number.format(report.classes), number.format(report.screens),
                number.format(plan.made.size), number.format(plan.made.count { it.selected })
            ),
            MaterialTheme.colorScheme.tertiary
        ) {
            if (report.builtWith.isNotEmpty()) Remark(stringResource(R.string.learned_built_with, report.builtWith.joinToString().isolated()))
            if (report.beyondReach.isNotEmpty()) Remark(stringResource(R.string.learned_beyond, report.beyondReach.joinToString().isolated()))
            if (plan.made.isNotEmpty()) Button(onOpen, Modifier.fillMaxWidth().padding(top = 12.dp)) { Text(stringResource(R.string.learned_go)) }
        }
        onLearn != null -> LearnState(Icons.Rounded.AutoFixHigh, stringResource(R.string.learn_title), stringResource(R.string.learn_text)) {
            Button(onLearn, Modifier.fillMaxWidth().padding(top = 12.dp)) { Text(stringResource(R.string.learn_start)) }
        }
    }
}

@Composable
private fun LearnState(icon: ImageVector, title: String, text: String, tint: Color = MaterialTheme.colorScheme.secondary, more: @Composable () -> Unit) =
    Patch(stitch = MaterialTheme.colorScheme.secondary) {
        Row {
            Icon(icon, null, Modifier.size(24.dp), tint = tint)
            Spacer(Modifier.width(12.dp))
            Column {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        more()
    }

@Composable
private fun Remark(text: String) =
    Text(text, Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

/** @param onChange Gets what is on and off now by key, or null to go back to what we would choose. */
fun LazyListScope.madeRows(
    all: List<PlannedMade>, wanted: String, showSwitches: Boolean, onShowSwitches: () -> Unit, onChange: (Map<String, Boolean>?) -> Unit
) {
    if (all.isEmpty()) return
    val (switches, patches) = all.partition { it.patch.kind == MadeKind.SWITCH }
    fun set(list: List<PlannedMade>, on: Boolean) = onChange(list.associate { it.patch.key to on })

    if (wanted.isEmpty()) item("made") {
        // What is all right to have on all at once leaves out the switches, which take trying
        SelectTitle(
            stringResource(R.string.made_for_app), "${all.count { it.selected }}/${all.size}",
            { onChange(null) }, { set(patches, true) }, { set(all, false) }
        )
        Text(stringResource(R.string.made_for_app_text), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    rows(patches, wanted, ::set)
    if (switches.isEmpty()) return
    if (wanted.isEmpty()) item("switches") {
        SectionTitle(stringResource(R.string.switches_title)) {
            TextButton(onShowSwitches) { Text(stringResource(if (showSwitches) R.string.hide else R.string.show_n, switches.size)) }
        }
        Text(stringResource(R.string.switches_text), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if (showSwitches || wanted.isNotEmpty()) rows(switches, wanted, ::set)
}

private fun LazyListScope.rows(patches: List<PlannedMade>, wanted: String, set: (List<PlannedMade>, Boolean) -> Unit) =
    items(patches, { "made/${it.patch.key}" }) { made ->
        val patch = made.patch
        val title = patch.title()
        val text = patch.text()
        if (wanted.isNotEmpty() && !title.contains(wanted, true) && !text.contains(wanted, true)) return@items
        var expanded by rememberSaveable { mutableStateOf(false) }
        val context = LocalContext.current
        Patch(Modifier.animateContentSize(), padding = PaddingValues(start = 16.dp, end = 12.dp, top = 10.dp, bottom = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).clickable { expanded = !expanded }) {
                    Text(title, style = MaterialTheme.typography.titleSmall)
                    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (expanded && patch.examples.isNotEmpty()) Text(
                        stringResource(R.string.found_in, patch.examples.joinToString().isolated()), Modifier.padding(top = 4.dp),
                        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Spacer(Modifier.width(8.dp))
                Switch(made.selected, { set(listOf(made), it) })
            }
            if (expanded && patch.kind == MadeKind.SWITCH) TextButton({
                context.openWeb("https://translate.google.com/?sl=en&tl=iw&text=${Uri.encode(patch.title)}")
            }) { Text(stringResource(R.string.translate)) }
        }
    }
