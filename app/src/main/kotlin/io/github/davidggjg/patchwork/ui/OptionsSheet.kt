@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package io.github.davidggjg.patchwork.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import io.github.davidggjg.patchwork.R
import io.github.davidggjg.patchwork.data.PlannedPatch
import io.github.davidggjg.patchwork.engine.OptionInfo
import io.github.davidggjg.patchwork.engine.OptionKind
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/** The options of a patch. Only what differs from its defaults is handed on. */
@Composable
fun OptionsSheet(patch: PlannedPatch, saved: Map<String, JsonElement>, onDismiss: () -> Unit, onSave: (Map<String, JsonElement>) -> Unit) {
    val values = remember { mutableStateMapOf<String, JsonElement>().apply { putAll(saved) } }
    // Starts the fields over after a reset, as they keep the text while it is typed
    var generation by remember { mutableStateOf(0) }
    val close = {
        val defaults = patch.info.options.associate { it.key to it.default }
        onSave(values.filter { (key, value) -> value != (defaults[key] ?: JsonNull) })
        onDismiss()
    }
    ModalBottomSheet(close, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(20.dp)
        ) {
            Text(translations().of(patch.info.name) ?: patch.info.name, style = MaterialTheme.typography.titleLarge)
            androidx.compose.runtime.key(generation) {
                patch.info.options.forEach { option ->
                    Option(option, values[option.key] ?: option.default) { value -> values[option.key] = value ?: JsonNull }
                }
            }
            Button(close, Modifier.fillMaxWidth()) { Text(stringResource(R.string.done)) }
            TextButton({ values.clear(); generation++ }, Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
                Text(stringResource(R.string.reset_options))
            }
        }
    }
}

@Composable
private fun Option(option: OptionInfo, value: JsonElement?, onChange: (JsonElement?) -> Unit) = Column {
    val words = translations()
    val title = words.of(option.title) ?: option.title ?: option.key
    val description = words.of(option.description) ?: option.description?.trim()
    val primitive = value as? JsonPrimitive
    if (option.kind == OptionKind.BOOLEAN) {
        SwitchRow(title, primitive?.booleanOrNull == true, description) { onChange(JsonPrimitive(it)) }
        return@Column
    }
    Text(title, style = MaterialTheme.typography.titleSmall)
    description?.takeIf { it.isNotEmpty() && it != title }?.let {
        Text(it, style = MaterialTheme.typography.bodySmall.foreign(), color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    // Which preset is chosen shows in the chips, so picking one has to refresh the field below
    var picked by remember { mutableStateOf(0) }
    if (option.presets.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        option.presets.forEach { (label, preset) ->
            FilterChip(value == preset, { onChange(preset); picked++ }, { Text(words.of(label) ?: label) })
        }
    }
    val min = option.min
    val max = option.max
    androidx.compose.runtime.key(picked) {
        when (option.kind) {
            OptionKind.INTEGER, OptionKind.DECIMAL -> if (min != null && max != null && max > min) {
                val whole = option.kind == OptionKind.INTEGER
                val now = primitive?.doubleOrNull ?: min
                val steps = ((max - min) / (option.step ?: if (whole) 1.0 else (max - min) / 100)).roundToInt() - 1
                Text(if (whole) now.roundToLong().toString() else "%.2f".format(now), style = MaterialTheme.typography.labelLarge)
                Slider(
                    now.toFloat(), { onChange(if (whole) JsonPrimitive(it.roundToLong()) else JsonPrimitive(it.toDouble())) },
                    valueRange = min.toFloat()..max.toFloat(), steps = steps.takeIf { it in 1..200 } ?: 0
                )
            } else TextOption(primitive?.contentOrNull, KeyboardType.Decimal, option.required) { text ->
                val number = text.trim()
                val parsed = if (option.kind == OptionKind.INTEGER) number.toLongOrNull()?.let { JsonPrimitive(it) } else number.toDoubleOrNull()?.let { JsonPrimitive(it) }
                if (number.isEmpty()) onChange(null) else if (parsed != null) onChange(parsed)
            }
            OptionKind.LIST -> TextOption(
                (value as? JsonArray)?.joinToString("\n") { (it as? JsonPrimitive)?.contentOrNull.orEmpty() }, KeyboardType.Text, option.required, 3,
                stringResource(R.string.one_per_line)
            ) { text -> onChange(JsonArray(text.lines().map { it.trim() }.filter { it.isNotEmpty() }.map { JsonPrimitive(it) })) }
            else -> {
                TextOption(primitive?.contentOrNull, KeyboardType.Text, option.required) { onChange(if (it.isEmpty()) null else JsonPrimitive(it)) }
                if (option.kind in PICKABLE) FilePick(option.kind) { onChange(JsonPrimitive(it)); picked++ }
            }
        }
    }
}

private val PICKABLE = setOf(OptionKind.FILE, OptionKind.IMAGE, OptionKind.FOLDER)

@Composable
private fun TextOption(initial: String?, keyboard: KeyboardType, required: Boolean, lines: Int = 1, hint: String? = null, onChange: (String) -> Unit) {
    var text by remember { mutableStateOf(initial.orEmpty()) }
    Field(
        text, { text = it; onChange(it) }, stringResource(R.string.value), Modifier.padding(top = 4.dp),
        lines = lines, keyboard = keyboard, error = required && text.isBlank(), supporting = hint
    )
}

/** Copies what is picked into the app, as the engine can only read files that are its own. */
@Composable
private fun FilePick(kind: OptionKind, onPicked: (String) -> Unit) {
    val ui = LocalUi.current
    val scope = rememberCoroutineScope()
    val done = { uri: android.net.Uri? ->
        if (uri != null) scope.launch {
            try {
                onPicked(ui.container.optionFiles.keep(uri, kind == OptionKind.FOLDER))
            } catch (e: Exception) {
                ui.say(e.message ?: e.toString())
            }
        }
        Unit
    }
    val file = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument(), done)
    val folder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree(), done)
    TextButton({ if (kind == OptionKind.FOLDER) folder.launch(null) else file.launch(arrayOf(if (kind == OptionKind.IMAGE) "image/*" else "*/*")) }) {
        Text(stringResource(if (kind == OptionKind.FOLDER) R.string.choose_folder else R.string.choose_file))
    }
}
