@file:OptIn(ExperimentalMaterial3Api::class)

package io.github.davidggjg.patchwork.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.text.format.Formatter
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImagePainter
import coil.compose.SubcomposeAsyncImage
import coil.compose.SubcomposeAsyncImageContent
import io.github.davidggjg.patchwork.R
import io.github.davidggjg.patchwork.data.Translations
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// The look of the app in one place: patches of cloth, held by a running stitch

/** Sews a dashed seam a little inside the edge. */
fun Modifier.stitched(color: Color, corner: Dp = 18.dp, inset: Dp = 5.dp, width: Dp = 1.5.dp) = drawWithContent {
    drawContent()
    val gap = inset.toPx()
    drawRoundRect(
        color = color,
        topLeft = Offset(gap, gap),
        size = Size(size.width - 2 * gap, size.height - 2 * gap),
        cornerRadius = CornerRadius((corner - inset).coerceAtLeast(2.dp).toPx()),
        style = Stroke(width.toPx(), cap = StrokeCap.Round, pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 5.dp.toPx())))
    )
}

/** Progress as a seam: what is done is sewn, what is not are the holes marked for it. */
@Composable
fun StitchProgress(fraction: Float?, modifier: Modifier = Modifier, running: Boolean = true) {
    val shown by animateFloatAsState(fraction ?: 0f, tween(500), label = "seam")
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val cloth = MaterialTheme.colorScheme.primaryContainer
    val hole = MaterialTheme.colorScheme.primary.copy(alpha = .35f)
    val thread = MaterialTheme.colorScheme.secondary
    val needle = MaterialTheme.colorScheme.onSurface
    Canvas(
        modifier.fillMaxWidth().height(34.dp).semantics {
            progressBarRangeInfo = if (fraction != null) ProgressBarRangeInfo(fraction, 0f..1f) else ProgressBarRangeInfo.Indeterminate
        }
    ) {
        val height = 22.dp.toPx()
        val top = (size.height - height) / 2
        drawRoundRect(cloth, Offset(0f, top), Size(size.width, height), CornerRadius(8.dp.toPx()))
        val margin = 12.dp.toPx()
        val count = ((size.width - 2 * margin) / 15.dp.toPx()).toInt().coerceAtLeast(1)
        val step = (size.width - 2 * margin) / count
        val length = step * .58f
        val y = size.height / 2
        fun x(at: Float) = if (rtl) size.width - margin - at else margin + at
        val sewn = shown * count
        for (i in 0 until count) {
            val start = i * step + (step - length) / 2
            val part = (sewn - i).coerceIn(0f, 1f)
            if (part < 1f) {
                drawCircle(hole, 1.4.dp.toPx(), Offset(x(start), y))
                drawCircle(hole, 1.4.dp.toPx(), Offset(x(start + length), y))
            }
            if (part > 0f) {
                drawLine(thread, Offset(x(start), y), Offset(x(start + length * part), y), 3.4.dp.toPx(), StrokeCap.Round)
            }
        }
        if (running && shown < 1f) {
            val head = x(shown * count * step)
            val direction = if (rtl) -1 else 1
            rotate(-24f * direction, Offset(head, y)) {
                drawLine(needle, Offset(head, y), Offset(head + 22.dp.toPx() * direction, y), 2.2.dp.toPx(), StrokeCap.Round)
                drawCircle(cloth, .7.dp.toPx(), Offset(head + 2.dp.toPx() * direction, y))
            }
        }
    }
}

@Composable
fun Patch(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    color: Color = MaterialTheme.colorScheme.surfaceContainerLow,
    stitch: Color? = null,
    padding: PaddingValues = PaddingValues(16.dp),
    content: @Composable ColumnScope.() -> Unit
) {
    val shape = MaterialTheme.shapes.medium
    val decorated = modifier.fillMaxWidth().then(if (stitch != null) Modifier.stitched(stitch) else Modifier)
    val colors = CardDefaults.cardColors(containerColor = color)
    if (onClick != null) {
        Card(onClick, decorated, shape = shape, colors = colors) { Column(Modifier.padding(padding), content = content) }
    } else {
        Card(decorated, shape = shape, colors = colors) { Column(Modifier.padding(padding), content = content) }
    }
}

/** A colored card that says something and may offer to do something about it. */
@Composable
fun Notice(
    icon: ImageVector, title: String, text: String? = null, modifier: Modifier = Modifier,
    kind: NoticeKind = NoticeKind.INFO, actions: (@Composable RowScope.() -> Unit)? = null
) {
    val colors = MaterialTheme.colorScheme
    val (background, foreground) = when (kind) {
        NoticeKind.INFO -> colors.primaryContainer to colors.onPrimaryContainer
        NoticeKind.GOOD -> colors.tertiaryContainer to colors.onTertiaryContainer
        NoticeKind.WARNING -> colors.secondaryContainer to colors.onSecondaryContainer
        NoticeKind.BAD -> colors.errorContainer to colors.onErrorContainer
    }
    Surface(modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium, color = background, contentColor = foreground) {
        Row(Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = if (actions == null) 14.dp else 6.dp)) {
            Icon(icon, null, Modifier.size(22.dp))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall)
                if (text != null) Text(text, Modifier.padding(top = 2.dp), style = MaterialTheme.typography.bodyMedium)
                if (actions != null) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, content = actions)
            }
        }
    }
}

enum class NoticeKind { INFO, GOOD, WARNING, BAD }

/** A text button in the color of the [Notice] around it. */
@Composable
fun NoticeButton(text: String, onClick: () -> Unit) = TextButton(
    onClick, colors = ButtonDefaults.textButtonColors(contentColor = LocalContentColor.current)
) { Text(text) }

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier, trailing: (@Composable () -> Unit)? = null) = Row(
    modifier.fillMaxWidth().padding(top = 12.dp, bottom = 2.dp).heightIn(min = 32.dp), verticalAlignment = Alignment.CenterVertically
) {
    Text(
        text, Modifier.weight(1f).semantics { heading() },
        style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface
    )
    trailing?.invoke()
}

@Composable
fun Tag(text: String, color: Color = MaterialTheme.colorScheme.surfaceVariant, content: Color = MaterialTheme.colorScheme.onSurfaceVariant, icon: ImageVector? = null) =
    Surface(shape = RoundedCornerShape(7.dp), color = color, contentColor = content) {
        Row(Modifier.padding(horizontal = 7.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            if (icon != null) {
                Icon(icon, null, Modifier.size(12.dp))
                Spacer(Modifier.width(4.dp))
            }
            Text(text, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }

@Composable
fun GoodTag(text: String, icon: ImageVector? = null) =
    Tag(text, MaterialTheme.colorScheme.tertiaryContainer, MaterialTheme.colorScheme.onTertiaryContainer, icon)

@Composable
fun ThreadTag(text: String, icon: ImageVector? = null) =
    Tag(text, MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.colorScheme.onSecondaryContainer, icon)

/** The icon of an app: from the device if it is there, else from the web, else its first letter. */
@Composable
fun AppIcon(packageName: String, name: String, url: String? = null, size: Dp = 48.dp, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val installed by produceState<Any?>(null, packageName) {
        value = withContext(Dispatchers.IO) { runCatching { context.packageManager.getApplicationIcon(packageName) }.getOrNull() }
    }
    RemoteIcon(installed ?: url, name, size, modifier)
}

@Composable
fun RemoteIcon(model: Any?, name: String, size: Dp = 48.dp, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(size * .26f)
    SubcomposeAsyncImage(model, null, modifier.size(size).clip(shape), contentScale = ContentScale.Crop) {
        if (painter.state is AsyncImagePainter.State.Success) SubcomposeAsyncImageContent() else LetterTile(name, size)
    }
}

@Composable
private fun LetterTile(name: String, size: Dp) = Box(
    Modifier.size(size).background(MaterialTheme.colorScheme.primaryContainer)
        .stitched(MaterialTheme.colorScheme.secondary, corner = size * .26f, inset = size * .09f, width = 1.2.dp),
    contentAlignment = Alignment.Center
) {
    Text(
        name.trim().firstOrNull { it.isLetterOrDigit() }?.uppercase() ?: "?",
        style = if (size >= 44.dp) MaterialTheme.typography.titleLarge else MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onPrimaryContainer
    )
}

@Composable
fun Bar(title: String, onBack: (() -> Unit)? = null, subtitle: String? = null, actions: @Composable RowScope.() -> Unit = {}) = TopAppBar(
    title = {
        Column {
            Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleLarge)
            if (subtitle != null) Text(
                subtitle, maxLines = 1, overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    },
    navigationIcon = {
        if (onBack != null) IconButton(onBack) {
            Icon(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.back))
        }
    },
    actions = actions,
    colors = TopAppBarDefaults.topAppBarColors(
        containerColor = MaterialTheme.colorScheme.background, scrolledContainerColor = MaterialTheme.colorScheme.surfaceVariant
    )
)

@Composable
fun Empty(icon: ImageVector, title: String, text: String, modifier: Modifier = Modifier, action: (@Composable () -> Unit)? = null) = Column(
    modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 40.dp), horizontalAlignment = Alignment.CenterHorizontally
) {
    Box(
        Modifier.size(84.dp).clip(MaterialTheme.shapes.large).background(MaterialTheme.colorScheme.primaryContainer)
            .stitched(MaterialTheme.colorScheme.secondary, corner = 24.dp, inset = 7.dp),
        contentAlignment = Alignment.Center
    ) { Icon(icon, null, Modifier.size(34.dp), tint = MaterialTheme.colorScheme.onPrimaryContainer) }
    Text(title, Modifier.padding(top = 20.dp), style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
    Text(
        text, Modifier.padding(top = 6.dp), style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center
    )
    if (action != null) {
        Spacer(Modifier.height(20.dp))
        action()
    }
}

@Composable
fun Loading(modifier: Modifier = Modifier) = Box(modifier.fillMaxWidth().padding(48.dp), contentAlignment = Alignment.Center) {
    CircularProgressIndicator(color = MaterialTheme.colorScheme.secondary)
}

/** A line of a settings list. The whole line reacts to a touch. */
@Composable
fun SettingRow(
    title: String, text: String? = null, icon: ImageVector? = null, enabled: Boolean = true,
    onClick: (() -> Unit)? = null, trailing: (@Composable () -> Unit)? = null
) = Row(
    Modifier.fillMaxWidth()
        .then(if (onClick != null) Modifier.clickable(enabled = enabled, onClick = onClick) else Modifier)
        .heightIn(min = 60.dp).padding(horizontal = 16.dp, vertical = 10.dp),
    verticalAlignment = Alignment.CenterVertically
) {
    if (icon != null) {
        Icon(icon, null, Modifier.size(22.dp), tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.width(16.dp))
    }
    Column(Modifier.weight(1f)) {
        Text(title, style = MaterialTheme.typography.bodyLarge)
        if (text != null) Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if (trailing != null) {
        Spacer(Modifier.width(12.dp))
        trailing()
    }
}

@Composable
fun SwitchRow(title: String, checked: Boolean, text: String? = null, icon: ImageVector? = null, enabled: Boolean = true, onChange: (Boolean) -> Unit) = Row(
    Modifier.fillMaxWidth()
        .toggleable(checked, enabled = enabled, role = Role.Switch, onValueChange = onChange)
        .heightIn(min = 60.dp).padding(horizontal = 16.dp, vertical = 10.dp),
    verticalAlignment = Alignment.CenterVertically
) {
    if (icon != null) {
        Icon(icon, null, Modifier.size(22.dp), tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.width(16.dp))
    }
    Column(Modifier.weight(1f)) {
        Text(title, style = MaterialTheme.typography.bodyLarge)
        if (text != null) Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    Spacer(Modifier.width(12.dp))
    Switch(checked, null, enabled = enabled)
}

@Composable
fun Confirm(
    title: String, text: String, confirm: String, onDismiss: () -> Unit, dangerous: Boolean = false,
    dismiss: String = stringResource(R.string.cancel), onConfirm: () -> Unit
) = AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(title) },
    text = { Text(text) },
    confirmButton = {
        TextButton({ onDismiss(); onConfirm() }) {
            Text(confirm, color = if (dangerous) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
        }
    },
    dismissButton = { TextButton(onDismiss) { Text(dismiss) } }
)

@Composable
fun Field(
    value: String, onChange: (String) -> Unit, label: String, modifier: Modifier = Modifier,
    hint: String? = null, lines: Int = 1, keyboard: KeyboardType = KeyboardType.Text, error: Boolean = false, supporting: String? = null
) = OutlinedTextField(
    value, onChange, modifier.fillMaxWidth(), label = { Text(label) },
    placeholder = hint?.let { { Text(it) } }, singleLine = lines == 1, minLines = lines, maxLines = if (lines == 1) 1 else 8,
    keyboardOptions = KeyboardOptions(keyboardType = keyboard), isError = error, supportingText = supporting?.let { { Text(it) } },
    shape = MaterialTheme.shapes.small
)

@Composable
fun Dot(color: Color, size: Dp = 8.dp) = Box(Modifier.size(size).clip(CircleShape).background(color))

/** Keeps a name or a version together when it is followed by text of the other direction. */
fun String.isolated() = "\u2068$this\u2069"

/** Text from elsewhere: it reads in its own direction, but stands on the side the screen reads from. */
@Composable
fun TextStyle.foreign() = copy(
    textDirection = TextDirection.Content,
    textAlign = if (LocalLayoutDirection.current == LayoutDirection.Rtl) TextAlign.Right else TextAlign.Left
)

/** The translations to show, which are none unless the app speaks Hebrew. */
@Composable
fun translations(): Translations {
    val all by LocalUi.current.container.translations.flow.collectAsStateWithLifecycle()
    val hebrew = LocalConfiguration.current.locales[0].language in setOf("iw", "he")
    return remember(all, hebrew) { if (hebrew) all else Translations() }
}

fun Context.openWeb(url: String) {
    runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}

/** What was copied last, as plain text. */
fun Context.pastedText(): String? =
    getSystemService(ClipboardManager::class.java).primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this)?.toString()

fun Context.copyText(text: String) =
    getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Patchwork", text))

fun Context.size(bytes: Long): String = Formatter.formatShortFileSize(this, bytes)
