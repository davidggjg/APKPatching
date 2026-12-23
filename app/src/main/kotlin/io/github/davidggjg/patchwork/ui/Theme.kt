package io.github.davidggjg.patchwork.ui

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.davidggjg.patchwork.R
import io.github.davidggjg.patchwork.data.ThemeMode

// Denim, sewn with ochre thread

private val Light = lightColorScheme(
    primary = Color(0xFF2B4373), onPrimary = Color.White,
    primaryContainer = Color(0xFFD3DDF0), onPrimaryContainer = Color(0xFF14233F),
    secondary = Color(0xFFB8741A), onSecondary = Color.White,
    secondaryContainer = Color(0xFFF8E3BF), onSecondaryContainer = Color(0xFF3E2600),
    tertiary = Color(0xFF2A7561), onTertiary = Color.White,
    tertiaryContainer = Color(0xFFCDEBDF), onTertiaryContainer = Color(0xFF07332A),
    error = Color(0xFFB3362B), onError = Color.White,
    errorContainer = Color(0xFFF9DCD8), onErrorContainer = Color(0xFF4A0F09),
    background = Color(0xFFEDF0F6), onBackground = Color(0xFF161C2B),
    surface = Color(0xFFEDF0F6), onSurface = Color(0xFF161C2B),
    surfaceVariant = Color(0xFFE1E7F1), onSurfaceVariant = Color(0xFF4C566B),
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color.White, surfaceContainer = Color(0xFFF7F9FC),
    surfaceContainerHigh = Color(0xFFF2F5FA), surfaceContainerHighest = Color(0xFFE1E7F1),
    outline = Color(0xFF7D889E), outlineVariant = Color(0xFFC6CFDE),
    inverseSurface = Color(0xFF1B2C4F), inverseOnSurface = Color(0xFFEDF0F6), inversePrimary = Color(0xFFF0B557)
)

private val Dark = darkColorScheme(
    primary = Color(0xFFA9BEE8), onPrimary = Color(0xFF142544),
    primaryContainer = Color(0xFF2B3F66), onPrimaryContainer = Color(0xFFDCE6FA),
    secondary = Color(0xFFF0B557), onSecondary = Color(0xFF3E2600),
    secondaryContainer = Color(0xFF57390B), onSecondaryContainer = Color(0xFFFCE4BB),
    tertiary = Color(0xFF7FCDB5), onTertiary = Color(0xFF07332A),
    tertiaryContainer = Color(0xFF1C4A3E), onTertiaryContainer = Color(0xFFCDEBDF),
    error = Color(0xFFF2A79E), onError = Color(0xFF4A0F09),
    errorContainer = Color(0xFF6B241C), onErrorContainer = Color(0xFFF9DCD8),
    background = Color(0xFF10151F), onBackground = Color(0xFFE6EAF3),
    surface = Color(0xFF10151F), onSurface = Color(0xFFE6EAF3),
    surfaceVariant = Color(0xFF252E3F), onSurfaceVariant = Color(0xFFAEB8CC),
    surfaceContainerLowest = Color(0xFF0C111A), surfaceContainerLow = Color(0xFF19202D), surfaceContainer = Color(0xFF161D29),
    surfaceContainerHigh = Color(0xFF1F2838), surfaceContainerHighest = Color(0xFF252E3F),
    outline = Color(0xFF7A869E), outlineVariant = Color(0xFF354054),
    inverseSurface = Color(0xFFE6EAF3), inverseOnSurface = Color(0xFF161C2B), inversePrimary = Color(0xFF2B4373)
)

@OptIn(ExperimentalTextApi::class)
private val Rubik = FontFamily(
    listOf(400, 500, 600, 700).map { weight ->
        Font(R.font.rubik, FontWeight(weight), variationSettings = FontVariation.Settings(FontVariation.weight(weight)))
    }
)

private fun style(size: Int, line: Int, weight: Int, spacing: Double = 0.0) = TextStyle(
    fontFamily = Rubik, fontSize = size.sp, lineHeight = line.sp, fontWeight = FontWeight(weight), letterSpacing = spacing.sp
)

private val Type = Typography(
    displayLarge = style(56, 60, 700, -1.0), displayMedium = style(44, 48, 700, -.8), displaySmall = style(34, 40, 700, -.5),
    headlineLarge = style(30, 36, 700, -.4), headlineMedium = style(26, 32, 700, -.3), headlineSmall = style(22, 28, 600, -.2),
    titleLarge = style(20, 26, 600, -.1), titleMedium = style(16, 22, 600), titleSmall = style(14, 20, 600),
    bodyLarge = style(16, 24, 400), bodyMedium = style(14, 21, 400), bodySmall = style(12, 17, 400),
    labelLarge = style(15, 20, 600), labelMedium = style(12, 16, 500), labelSmall = style(11, 15, 500)
)

private val Corners = Shapes(
    extraSmall = RoundedCornerShape(8.dp), small = RoundedCornerShape(12.dp), medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(24.dp), extraLarge = RoundedCornerShape(30.dp)
)

/** Text that has to line up: versions, sizes, log lines. */
val Mono = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 12.sp, lineHeight = 17.sp)

@Composable
fun isDark(mode: ThemeMode) = when (mode) {
    ThemeMode.SYSTEM -> isSystemInDarkTheme()
    ThemeMode.LIGHT -> false
    ThemeMode.DARK -> true
}

@Composable
fun PatchworkTheme(mode: ThemeMode, wallpaperColors: Boolean, content: @Composable () -> Unit) {
    val dark = isDark(mode)
    val colors: ColorScheme = when {
        wallpaperColors && Build.VERSION.SDK_INT >= 31 ->
            LocalContext.current.let { if (dark) dynamicDarkColorScheme(it) else dynamicLightColorScheme(it) }
        dark -> Dark
        else -> Light
    }
    MaterialTheme(colorScheme = colors, typography = Type, shapes = Corners, content = content)
}
