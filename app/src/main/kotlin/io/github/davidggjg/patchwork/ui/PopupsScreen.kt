@file:OptIn(ExperimentalMaterial3Api::class)

package io.github.davidggjg.patchwork.ui

import android.app.Activity
import android.content.Context
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Campaign
import androidx.compose.material.icons.rounded.ChatBubble
import androidx.compose.material.icons.rounded.Celebration
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.WavingHand
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.graphics.toColorInt
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.davidggjg.patchwork.R
import io.github.davidggjg.patchwork.data.SavedPopup
import io.github.davidggjg.patchwork.engine.ButtonAction
import io.github.davidggjg.patchwork.engine.Frequency
import io.github.davidggjg.patchwork.engine.PatchworkJson
import io.github.davidggjg.patchwork.engine.Popup
import io.github.davidggjg.patchwork.engine.PopupButton
import io.github.davidggjg.patchwork.engine.PopupRules
import io.github.davidggjg.patchwork.engine.PopupType
import io.github.davidggjg.patchwork.hook.DialogRenderer
import io.github.davidggjg.patchwork.hook.DialogSpec
import org.json.JSONObject
import java.util.UUID

@Composable
fun SavedPopup.title(): String =
    name.ifBlank { popup.title }.ifBlank { popup.message.lineSequence().first() }.ifBlank { stringResource(R.string.untitled) }

/** Shows a popup exactly the way a patched app does, by the very code that goes into one. */
fun preview(activity: Activity, popup: Popup) {
    // Trying out "close the app" should not close this one
    val harmless = popup.copy(html = popup.html.replace("Popup.exit(", "Popup.close("), buttons = popup.buttons.map { if (it.action == ButtonAction.EXIT) it.copy(action = ButtonAction.DISMISS) else it })
    DialogRenderer.show(activity, DialogSpec(JSONObject(PatchworkJson.encodeToString(Popup.serializer(), harmless)))) {}
}

private class Template(val name: Int, val text: Int, val icon: ImageVector, val make: Context.() -> Popup)

private val TEMPLATES = listOf(
    Template(R.string.template_welcome, R.string.template_welcome_text, Icons.Rounded.WavingHand) {
        Popup(
            id = "", title = getString(R.string.sample_welcome_title), message = getString(R.string.sample_welcome_message), accent = "#2B4373",
            buttons = listOf(PopupButton(getString(R.string.sample_start))), rules = PopupRules(frequency = Frequency.ONCE)
        )
    },
    Template(R.string.template_news, R.string.template_news_text, Icons.Rounded.AutoAwesome) {
        Popup(
            id = "", type = PopupType.SHEET, title = getString(R.string.sample_news_title), message = getString(R.string.sample_news_message),
            accent = "#2A7561", buttons = listOf(PopupButton(getString(R.string.sample_got_it))), rules = PopupRules(frequency = Frequency.VERSION)
        )
    },
    Template(R.string.template_group, R.string.template_group_text, Icons.Rounded.Groups) {
        Popup(
            id = "", title = getString(R.string.sample_group_title), message = getString(R.string.sample_group_message), accent = "#B8741A",
            buttons = listOf(
                PopupButton(getString(R.string.sample_join), ButtonAction.URL, "https://"), PopupButton(getString(R.string.sample_later))
            ),
            neverAgain = true, neverAgainText = getString(R.string.never_again), rules = PopupRules(frequency = Frequency.EVERY_N, everyN = 5)
        )
    },
    Template(R.string.template_banner, R.string.template_banner_text, Icons.Rounded.Campaign) {
        Popup(
            id = "", type = PopupType.BANNER, title = getString(R.string.sample_banner_title), message = getString(R.string.sample_banner_message),
            accent = "#2B4373", rules = PopupRules(frequency = Frequency.DAILY)
        )
    },
    Template(R.string.template_greeting, R.string.template_greeting_text, Icons.Rounded.Celebration) {
        Popup(
            id = "", title = getString(R.string.sample_greeting_title), message = getString(R.string.sample_greeting_message), accent = "#7A3E8E",
            buttons = listOf(PopupButton(getString(R.string.sample_thanks))), rules = PopupRules(frequency = Frequency.DAILY, days = listOf(6))
        )
    },
    Template(R.string.template_credit, R.string.template_credit_text, Icons.Rounded.Info) {
        Popup(id = "", type = PopupType.TOAST, message = getString(R.string.sample_credit_message))
    },
    Template(R.string.template_blank, R.string.template_blank_text, Icons.Rounded.Edit) {
        Popup(id = "", buttons = listOf(PopupButton(getString(R.string.sample_got_it))))
    }
)

@Composable
fun PopupsScreen() {
    val ui = LocalUi.current
    val store = ui.container.popups
    val library by store.flow.collectAsStateWithLifecycle()
    var creating by rememberSaveable { mutableStateOf(false) }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background, contentWindowInsets = WindowInsets(0),
        topBar = { Bar(stringResource(R.string.tab_popups)) },
        floatingActionButton = {
            if (library.popups.isNotEmpty()) ExtendedFloatingActionButton(
                { creating = true }, containerColor = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary
            ) {
                Icon(Icons.Rounded.Add, null)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.new_popup))
            }
        }
    ) { padding ->
        if (library.popups.isEmpty()) Empty(
            Icons.Rounded.ChatBubble, stringResource(R.string.no_popups), stringResource(R.string.no_popups_text), Modifier.padding(padding)
        ) { Button({ creating = true }) { Text(stringResource(R.string.new_popup)) } }
        else LazyColumn(
            Modifier.padding(padding), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item("about") {
                Text(
                    stringResource(R.string.popups_about), Modifier.padding(bottom = 4.dp), style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            items(library.popups, { it.popup.id }) { saved -> PopupCard(saved) { ui.go("popup/${saved.popup.id}") } }
        }
    }

    if (creating) ModalBottomSheet({ creating = false }) {
        val context = LocalContext.current
        Text(stringResource(R.string.start_from), Modifier.padding(horizontal = 20.dp, vertical = 4.dp), style = MaterialTheme.typography.titleLarge)
        LazyColumn(Modifier.navigationBarsPadding(), contentPadding = PaddingValues(vertical = 8.dp)) {
            items(TEMPLATES) { template ->
                SettingRow(stringResource(template.name), stringResource(template.text), template.icon, onClick = {
                    val id = UUID.randomUUID().toString().take(8)
                    store.update {
                        it.copy(popups = listOf(SavedPopup(template.make(context).copy(id = id), editedAt = System.currentTimeMillis())) + it.popups)
                    }
                    creating = false
                    ui.go("popup/$id")
                })
            }
        }
    }
}

fun accentOf(popup: Popup): Color = runCatching { Color(popup.accent.toColorInt()) }.getOrDefault(Color(0xFF2B4373))

@Composable
private fun PopupCard(saved: SavedPopup, onClick: () -> Unit) {
    val activity = LocalActivity.current
    Patch(onClick = onClick, padding = PaddingValues(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Miniature(saved.popup)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(saved.title(), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    "${stringResource(saved.popup.type.label())} · ${stringResource(saved.popup.rules.frequency.label())}",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (saved.everywhere) {
                    Spacer(Modifier.height(6.dp))
                    ThreadTag(stringResource(R.string.in_every_app))
                }
            }
            IconButton({ activity?.let { preview(it, saved.popup) } }) {
                Icon(Icons.Rounded.PlayArrow, stringResource(R.string.preview), tint = MaterialTheme.colorScheme.primary)
            }
        }
    }
}

/** A phone the size of a thumbnail, with the popup where it will show up. */
@Composable
private fun Miniature(popup: Popup) {
    val accent = accentOf(popup)
    val card = MaterialTheme.colorScheme.surfaceContainerLow
    Box(Modifier.size(44.dp, 64.dp).clip(RoundedCornerShape(9.dp)).background(MaterialTheme.colorScheme.primaryContainer).padding(4.dp)) {
        @Composable
        fun line(width: Float, color: Color) = Box(Modifier.fillMaxWidth(width).height(3.dp).clip(RoundedCornerShape(2.dp)).background(color))
        val shape = RoundedCornerShape(5.dp)
        when (popup.type) {
            PopupType.DIALOG, PopupType.SHEET -> Column(
                Modifier.align(if (popup.type == PopupType.SHEET) Alignment.BottomCenter else Alignment.Center)
                    .fillMaxWidth().fillMaxHeight(if (popup.type == PopupType.SHEET) .55f else .6f).clip(shape).background(card).padding(5.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                line(.6f, accent)
                line(1f, MaterialTheme.colorScheme.outlineVariant)
                line(.8f, MaterialTheme.colorScheme.outlineVariant)
                Spacer(Modifier.weight(1f))
                Box(Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)).background(accent))
            }
            PopupType.BANNER -> Row(Modifier.align(Alignment.TopCenter).fillMaxWidth().height(14.dp).clip(shape).background(accent)) {}
            PopupType.TOAST -> Row(Modifier.align(Alignment.BottomCenter).padding(bottom = 6.dp).fillMaxWidth(.8f).height(9.dp).clip(shape).background(MaterialTheme.colorScheme.inverseSurface)) {}
        }
    }
}

fun PopupType.label() = when (this) {
    PopupType.DIALOG -> R.string.type_dialog
    PopupType.SHEET -> R.string.type_sheet
    PopupType.BANNER -> R.string.type_banner
    PopupType.TOAST -> R.string.type_toast
}

fun Frequency.label() = when (this) {
    Frequency.ALWAYS -> R.string.frequency_always
    Frequency.ONCE -> R.string.frequency_once
    Frequency.DAILY -> R.string.frequency_daily
    Frequency.EVERY_N -> R.string.frequency_every_n
    Frequency.VERSION -> R.string.frequency_version
}
