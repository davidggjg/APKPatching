@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package io.github.davidggjg.patchwork.ui

import android.text.format.DateUtils
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import io.github.davidggjg.patchwork.R
import io.github.davidggjg.patchwork.data.SavedPopup
import io.github.davidggjg.patchwork.engine.ButtonAction
import io.github.davidggjg.patchwork.engine.Frequency
import io.github.davidggjg.patchwork.engine.ImageStyle
import io.github.davidggjg.patchwork.engine.Popup
import io.github.davidggjg.patchwork.engine.PopupButton
import io.github.davidggjg.patchwork.engine.PopupCode
import io.github.davidggjg.patchwork.engine.PopupRules
import io.github.davidggjg.patchwork.engine.PopupTheme
import io.github.davidggjg.patchwork.engine.PopupType
import java.io.File
import java.text.DateFormatSymbols
import java.util.Calendar
import java.util.TimeZone
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

private val ACCENTS = listOf("#2B4373", "#B8741A", "#2A7561", "#B3362B", "#7A3E8E", "#0E7490", "#3F3F46", "#C2410C")

/** The editor of one popup. Every change is kept right away, so there is nothing to forget to save. */
@Composable
fun PopupScreen(id: String) {
    val ui = LocalUi.current
    val container = ui.container
    val activity = LocalActivity.current
    val scope = rememberCoroutineScope()
    val initial = remember(id) { container.popups.value.popups.firstOrNull { it.popup.id == id } }
    if (initial == null) {
        LaunchedEffect(Unit) { ui.back() }
        return
    }
    var saved by remember(id) { mutableStateOf(initial) }
    var deleting by remember { mutableStateOf(false) }

    fun change(next: SavedPopup) {
        saved = next.copy(editedAt = System.currentTimeMillis())
        container.popups.update { library -> library.copy(popups = library.popups.map { if (it.popup.id == id) saved else it }) }
    }
    fun edit(change: Popup.() -> Popup) = change(saved.copy(popup = saved.popup.change()))
    fun rules(change: PopupRules.() -> PopupRules) = edit { copy(rules = rules.change()) }

    val popup = saved.popup
    val pickImage = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) scope.launch {
            try {
                val path = container.backups.keepImage(uri, id)
                edit { copy(image = path) }
            } catch (e: java.io.IOException) {
                ui.say(e.message ?: e.toString())
            }
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            Bar(saved.title(), ui::back, stringResource(R.string.saved_as_you_go)) {
                IconButton({ deleting = true }) { Icon(Icons.Rounded.Delete, stringResource(R.string.delete)) }
            }
        },
        bottomBar = {
            Surface(color = MaterialTheme.colorScheme.surfaceContainer, shadowElevation = 6.dp) {
                Button(
                    { activity?.let { preview(it, saved.popup) } },
                    Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 12.dp),
                    contentPadding = PaddingValues(14.dp)
                ) {
                    Icon(Icons.Rounded.PlayArrow, null, Modifier.size(20.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.preview))
                }
            }
        }
    ) { padding ->
        Column(
            Modifier.padding(padding).imePadding().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Choice(listOf(false, true), popup.byCode, { if (it) R.string.by_code else R.string.ready_made }) { coded ->
                // The code starts out as what the popup looks like now, so there is something to change
                edit { copy(byCode = coded, html = if (coded && html.isBlank()) PopupCode.of(this) else html) }
            }
            if (popup.byCode) CodeEditor(popup, { pickImage.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }, ::edit)
            else {
                Choice(PopupType.entries, popup.type, { it.label() }) { edit { copy(type = it) } }

                // What it says
                Patch {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (popup.type != PopupType.TOAST) Field(popup.title, { edit { copy(title = it) } }, stringResource(R.string.popup_title))
                        Field(
                            popup.message, { edit { copy(message = it) } }, stringResource(R.string.popup_message),
                            lines = if (popup.type == PopupType.TOAST) 1 else 4
                        )
                    }
                }

                if (popup.type != PopupType.TOAST) {
                    SectionTitle(stringResource(R.string.look))
                    Patch {
                        Text(stringResource(R.string.accent), style = MaterialTheme.typography.titleSmall)
                        Accents(popup) { edit { copy(accent = it) } }
                        Spacer(Modifier.padding(top = 14.dp))
                        Text(stringResource(R.string.image), Modifier.padding(bottom = 8.dp), style = MaterialTheme.typography.titleSmall)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (popup.image.isNotEmpty()) {
                                RemoteIcon(File(popup.image), "", 56.dp)
                                Spacer(Modifier.width(12.dp))
                            }
                            TextButton({ pickImage.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }) {
                                Icon(Icons.Rounded.Image, null, Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(stringResource(if (popup.image.isEmpty()) R.string.add_image else R.string.change_image))
                            }
                            if (popup.image.isNotEmpty()) TextButton({ edit { copy(image = "") } }) { Text(stringResource(R.string.remove)) }
                        }
                        if (popup.image.isNotEmpty() && popup.type != PopupType.BANNER) Choice(ImageStyle.entries, popup.imageStyle, {
                            if (it == ImageStyle.ICON) R.string.image_icon else R.string.image_cover
                        }) { edit { copy(imageStyle = it) } }
                        Spacer(Modifier.padding(top = 14.dp))
                        Text(stringResource(R.string.theme), Modifier.padding(bottom = 8.dp), style = MaterialTheme.typography.titleSmall)
                        Choice(PopupTheme.entries, popup.theme, {
                            when (it) {
                                PopupTheme.AUTO -> R.string.theme_auto
                                PopupTheme.LIGHT -> R.string.theme_light
                                PopupTheme.DARK -> R.string.theme_dark
                            }
                        }) { edit { copy(theme = it) } }
                        if (popup.type == PopupType.BANNER) Steps(
                            stringResource(R.string.banner_duration), stringResource(R.string.seconds, popup.duration), popup.duration, 2..30
                        ) { edit { copy(duration = it) } }
                    }
                }

                if (popup.type == PopupType.DIALOG || popup.type == PopupType.SHEET) {
                    SectionTitle(stringResource(R.string.buttons))
                    popup.buttons.forEachIndexed { index, button ->
                        ButtonCard(button, { next -> edit { copy(buttons = buttons.toMutableList().also { it[index] = next }) } }) {
                            edit { copy(buttons = buttons.filterIndexed { i, _ -> i != index }) }
                        }
                    }
                    val ok = stringResource(R.string.sample_got_it)
                    if (popup.buttons.size < 3) TextButton({ edit { copy(buttons = buttons + PopupButton(ok)) } }) {
                        Icon(Icons.Rounded.Add, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.add_button))
                    }

                    SectionTitle(stringResource(R.string.closing))
                    Patch(padding = PaddingValues(vertical = 4.dp)) {
                        SwitchRow(stringResource(R.string.cancelable), popup.cancelable, stringResource(R.string.cancelable_text)) { edit { copy(cancelable = it) } }
                        SwitchRow(stringResource(R.string.never_option), popup.neverAgain, stringResource(R.string.never_option_text)) { edit { copy(neverAgain = it) } }
                        if (popup.neverAgain) Field(
                            popup.neverAgainText, { edit { copy(neverAgainText = it) } }, stringResource(R.string.never_label),
                            Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
                        )
                        Steps(
                            stringResource(R.string.countdown), if (popup.countdown == 0) stringResource(R.string.none) else stringResource(R.string.seconds, popup.countdown),
                            popup.countdown, 0..30, Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                        ) { edit { copy(countdown = it) } }
                    }
                }
            }

            SectionTitle(stringResource(R.string.when_to_show))
            Patch { RuleEditor(popup.rules, ::rules) }

            SectionTitle(stringResource(R.string.where_to_show))
            Patch(padding = PaddingValues(vertical = 4.dp)) {
                SwitchRow(stringResource(R.string.in_every_app), saved.everywhere, stringResource(R.string.in_every_app_text)) { change(saved.copy(everywhere = it)) }
            }
            Field(saved.name, { change(saved.copy(name = it)) }, stringResource(R.string.popup_name), supporting = stringResource(R.string.popup_name_text))
        }
    }

    if (deleting) Confirm(
        stringResource(R.string.delete_popup), stringResource(R.string.delete_popup_text), stringResource(R.string.delete), { deleting = false }, dangerous = true
    ) {
        ui.back()
        container.popups.update { library -> library.copy(popups = library.popups.filter { it.popup.id != id }) }
    }
}

/** The popup as a page of code: to be written here, or somewhere else and pasted. */
@Composable
private fun CodeEditor(popup: Popup, pickImage: () -> Unit, edit: (Popup.() -> Popup) -> Unit) {
    val ui = LocalUi.current
    val context = LocalContext.current
    var resetting by remember { mutableStateOf(false) }
    val copied = stringResource(R.string.copied)
    val noCode = stringResource(R.string.no_code)
    val request = stringResource(R.string.code_request)

    Patch {
        Text(stringResource(R.string.code_text), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilledTonalButton({ context.copyText(popup.html); ui.say(copied) }, Modifier.weight(1f)) {
                Icon(Icons.Rounded.ContentCopy, null, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.copy), maxLines = 1)
            }
            FilledTonalButton({
                val pasted = context.pastedText()?.let(PopupCode::from)
                if (pasted == null) ui.say(noCode) else edit { copy(html = pasted) }
            }, Modifier.weight(1f)) {
                Icon(Icons.Rounded.ContentPaste, null, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.paste), maxLines = 1)
            }
        }
        TextButton({ context.copyText(request + "\n\n" + popup.html); ui.say(copied) }) {
            Icon(Icons.Rounded.AutoAwesome, null, Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text(stringResource(R.string.copy_for_chat))
        }
    }

    // Code reads from left to right, whatever language the app speaks
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        OutlinedTextField(
            popup.html, { edit { copy(html = it) } }, Modifier.fillMaxWidth().semantics { testTag = "code" },
            minLines = 10, maxLines = 18, shape = MaterialTheme.shapes.small,
            textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace, textDirection = TextDirection.Ltr),
            keyboardOptions = KeyboardOptions(KeyboardCapitalization.None, autoCorrectEnabled = false)
        )
    }
    TextButton({ resetting = true }) {
        Icon(Icons.Rounded.Refresh, null, Modifier.size(18.dp))
        Spacer(Modifier.width(6.dp))
        Text(stringResource(R.string.code_reset))
    }

    Patch {
        Text(stringResource(R.string.image), style = MaterialTheme.typography.titleSmall)
        Text(stringResource(R.string.code_image), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (popup.image.isNotEmpty()) {
                RemoteIcon(File(popup.image), "", 56.dp)
                Spacer(Modifier.width(12.dp))
            }
            TextButton(pickImage) {
                Icon(Icons.Rounded.Image, null, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(if (popup.image.isEmpty()) R.string.add_image else R.string.change_image))
            }
            if (popup.image.isNotEmpty()) TextButton({ edit { copy(image = "") } }) { Text(stringResource(R.string.remove)) }
        }
    }
    Patch(padding = PaddingValues(vertical = 4.dp)) {
        SwitchRow(stringResource(R.string.code_back), popup.cancelable, stringResource(R.string.code_back_text)) { edit { copy(cancelable = it) } }
    }

    if (resetting) Confirm(
        stringResource(R.string.code_reset), stringResource(R.string.code_reset_text), stringResource(R.string.code_reset_confirm), { resetting = false }, dangerous = true
    ) { edit { copy(html = PopupCode.of(this)) } }
}

@Composable
fun <T> Choice(options: List<T>, selected: T, label: (T) -> Int, onSelect: (T) -> Unit) = SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
    options.forEachIndexed { index, option ->
        SegmentedButton(
            option == selected, { onSelect(option) }, SegmentedButtonDefaults.itemShape(index, options.size), icon = {},
            colors = SegmentedButtonDefaults.colors(
                activeContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                activeContentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                inactiveContainerColor = MaterialTheme.colorScheme.surfaceContainerLow
            )
        ) { Text(stringResource(label(option)), maxLines = 1, overflow = TextOverflow.Ellipsis) }
    }
}

@Composable
private fun Accents(popup: Popup, onPick: (String) -> Unit) {
    val current = accentOf(popup)
    FlowRow(Modifier.padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ACCENTS.forEach { hex ->
            val color = accentOf(Popup(id = "", accent = hex))
            Box(
                Modifier.size(42.dp).clip(CircleShape).background(color).clickable { onPick(hex) }.semantics { contentDescription = hex },
                contentAlignment = Alignment.Center
            ) { if (color == current) Icon(Icons.Rounded.Check, stringResource(R.string.chosen), tint = Color.White) }
        }
    }
    var text by remember(popup.accent) { mutableStateOf(popup.accent) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Field(
            text,
            {
                text = it.trim()
                if (isColor(text)) onPick(text)
            },
            stringResource(R.string.color_code), Modifier.weight(1f), error = !isColor(text)
        )
        Spacer(Modifier.width(12.dp))
        Box(Modifier.size(42.dp).clip(CircleShape).background(current).border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape))
    }
}

private fun isColor(text: String) = Regex("#[0-9a-fA-F]{6}").matches(text)

@Composable
private fun ButtonCard(button: PopupButton, onChange: (PopupButton) -> Unit, onRemove: () -> Unit) = Patch {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Field(button.text, { onChange(button.copy(text = it)) }, stringResource(R.string.button_text), Modifier.weight(1f))
        IconButton(onRemove) { Icon(Icons.Rounded.Delete, stringResource(R.string.remove)) }
    }
    FlowRow(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ButtonAction.entries.forEach { action ->
            FilterChip(button.action == action, { onChange(button.copy(action = action)) }, { Text(stringResource(action.label())) })
        }
    }
    if (button.action.needsValue) {
        val isUrl = button.action == ButtonAction.URL
        val wrong = isUrl && !Regex("[a-zA-Z][\\w+.-]*:.+").matches(button.value) || button.value.isBlank()
        Field(
            button.value, { onChange(button.copy(value = it)) }, stringResource(if (isUrl) R.string.address else R.string.text_to_use),
            hint = if (isUrl) "https://…" else null, keyboard = if (isUrl) KeyboardType.Uri else KeyboardType.Text, error = wrong
        )
    }
}

private fun ButtonAction.label() = when (this) {
    ButtonAction.DISMISS -> R.string.action_dismiss
    ButtonAction.URL -> R.string.action_url
    ButtonAction.COPY -> R.string.action_copy
    ButtonAction.SHARE -> R.string.action_share
    ButtonAction.NEVER -> R.string.action_never
    ButtonAction.EXIT -> R.string.action_exit
}

@Composable
private fun Steps(title: String, value: String, current: Int, range: IntRange, modifier: Modifier = Modifier, onChange: (Int) -> Unit) = Column(modifier.padding(top = 6.dp)) {
    Row {
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        Text(value, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.secondary)
    }
    Slider(current.toFloat(), { onChange(it.roundToInt()) }, valueRange = range.first.toFloat()..range.last.toFloat())
}

@Composable
private fun RuleEditor(rules: PopupRules, change: (PopupRules.() -> PopupRules) -> Unit) = Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Frequency.entries.forEach { frequency ->
            FilterChip(rules.frequency == frequency, { change { copy(frequency = frequency) } }, { Text(stringResource(frequency.label())) })
        }
    }
    if (rules.frequency == Frequency.EVERY_N) Steps(
        stringResource(R.string.every_how_many), pluralStringResource(R.plurals.launches, rules.everyN, rules.everyN), rules.everyN, 2..30
    ) { change { copy(everyN = it) } }
    val noLimit = stringResource(R.string.no_limit)
    if (rules.frequency != Frequency.ONCE) Steps(
        stringResource(R.string.max_shows), if (rules.maxShows == 0) noLimit else rules.maxShows.toString(), rules.maxShows, 0..50
    ) { change { copy(maxShows = it) } }
    Steps(
        stringResource(R.string.after_launches), pluralStringResource(R.plurals.launches, rules.minLaunches, rules.minLaunches), rules.minLaunches, 0..30
    ) { change { copy(minLaunches = it) } }
    Steps(
        stringResource(R.string.delay), stringResource(R.string.seconds, (rules.delayMs / 1000).toInt()), (rules.delayMs / 1000).toInt(), 0..60
    ) { change { copy(delayMs = it * 1000L) } }

    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    Text(stringResource(R.string.days), style = MaterialTheme.typography.bodyLarge)
    val locale = LocalConfiguration.current.locales[0]
    val names = remember(locale) { DateFormatSymbols.getInstance(locale).shortWeekdays }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        (1..7).forEach { day ->
            // None marked means every day, so marking all of them is the same as marking none
            FilterChip(day in rules.days, {
                change { copy(days = (if (day in days) days - day else days + day).sorted().takeIf { it.size < 7 }.orEmpty()) }
            }, { Text(names[day]) })
        }
    }
    Row {
        Text(stringResource(R.string.hours), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        Text(
            if (rules.fromHour == 0 && rules.toHour == 24) stringResource(R.string.all_day) else "%02d:00–%02d:00".format(rules.fromHour, rules.toHour),
            style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.secondary
        )
    }
    RangeSlider(
        rules.fromHour.toFloat()..rules.toHour.toFloat(),
        { range -> if (range.endInclusive.roundToInt() > range.start.roundToInt()) change { copy(fromHour = range.start.roundToInt(), toHour = range.endInclusive.roundToInt()) } },
        valueRange = 0f..24f
    )
    DateRow(stringResource(R.string.from_date), rules.startAt, false) { change { copy(startAt = it) } }
    DateRow(stringResource(R.string.until_date), rules.endAt, true) { change { copy(endAt = it) } }
}

/** A day to start or end on, whole days in the time zone of this device. */
@Composable
private fun DateRow(title: String, value: Long, endOfDay: Boolean, onChange: (Long) -> Unit) {
    var picking by remember { mutableStateOf(false) }
    val context = LocalContext.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        if (value != 0L) TextButton({ onChange(0) }) { Text(stringResource(R.string.clear)) }
        TextButton({ picking = true }) {
            Text(if (value == 0L) stringResource(R.string.no_limit) else DateUtils.formatDateTime(context, value, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_YEAR))
        }
    }
    if (picking) {
        val state = rememberDatePickerState(value.takeIf { it != 0L }?.let(::toUtcDay))
        DatePickerDialog({ picking = false }, confirmButton = {
            TextButton({
                state.selectedDateMillis?.let { onChange(fromUtcDay(it, endOfDay)) }
                picking = false
            }) { Text(stringResource(R.string.done)) }
        }, dismissButton = { TextButton({ picking = false }) { Text(stringResource(R.string.cancel)) } }) { DatePicker(state) }
    }
}

// The picker counts days in UTC

private fun toUtcDay(time: Long): Long {
    val local = Calendar.getInstance().apply { timeInMillis = time }
    return Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
        clear()
        set(local[Calendar.YEAR], local[Calendar.MONTH], local[Calendar.DAY_OF_MONTH])
    }.timeInMillis
}

private fun fromUtcDay(day: Long, endOfDay: Boolean): Long {
    val utc = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply { timeInMillis = day }
    return Calendar.getInstance().apply {
        clear()
        set(utc[Calendar.YEAR], utc[Calendar.MONTH], utc[Calendar.DAY_OF_MONTH])
        if (endOfDay) {
            add(Calendar.DAY_OF_MONTH, 1)
            add(Calendar.MILLISECOND, -1)
        }
    }.timeInMillis
}
