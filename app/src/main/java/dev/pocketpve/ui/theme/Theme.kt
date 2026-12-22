@file:OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)

package dev.pocketpve.ui.theme

import android.app.Activity
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import dev.pocketpve.R

object Ink {
    val bg = Color(0xFF0A0A0A)
    val elevated = Color(0xFF111111)
    val surface = Color(0xFF161616)
    val field = Color(0xFF1C1C1C)
    val chip = Color(0xFF242424)
    val line = Color(0xFF2A2A2A)
    val lineStrong = Color(0xFF3A3A3A)
    val text = Color(0xFFF3F3F3)
    val secondary = Color(0xFFA3A3A3)
    val tertiary = Color(0xFF8A8A8A)
    val white = Color(0xFFF4F4F5)
    val black = Color(0xFF0A0A0A)
    val focus = Color(0xFF8AB4FF)
    val ok = Color(0xFF8FDBB0)
    val okBg = Color(0xFF13261C)
    val warn = Color(0xFFE6C37A)
    val warnBg = Color(0xFF2A2416)
    val danger = Color(0xFFF07178)
    val dangerBg = Color(0xFF2A1618)
    val paused = Color(0xFFE6C37A)
    val cpu = Color(0xFFF3F3F3)
    val ram = Color(0xFF9BB0C9)
    val track = Color(0xFF2A2A2A)
}

private val Inter = FontFamily(
    Font(R.font.inter, FontWeight.Normal, variationSettings = FontVariation.Settings(FontVariation.weight(400))),
    Font(R.font.inter, FontWeight.Medium, variationSettings = FontVariation.Settings(FontVariation.weight(500))),
    Font(R.font.inter, FontWeight.SemiBold, variationSettings = FontVariation.Settings(FontVariation.weight(600))),
    Font(R.font.inter, FontWeight.Bold, variationSettings = FontVariation.Settings(FontVariation.weight(700))),
)

val Mono = FontFamily(
    Font(R.font.jetbrains_mono, FontWeight.Normal, variationSettings = FontVariation.Settings(FontVariation.weight(400))),
    Font(R.font.jetbrains_mono, FontWeight.Medium, variationSettings = FontVariation.Settings(FontVariation.weight(500))),
)

private val Type = Typography(
    headlineMedium = TextStyle(fontFamily = Inter, fontWeight = FontWeight.SemiBold, fontSize = 28.sp, letterSpacing = (-0.4).sp),
    headlineSmall = TextStyle(fontFamily = Inter, fontWeight = FontWeight.SemiBold, fontSize = 22.sp, letterSpacing = (-0.2).sp),
    titleLarge = TextStyle(fontFamily = Inter, fontWeight = FontWeight.SemiBold, fontSize = 20.sp),
    titleMedium = TextStyle(fontFamily = Inter, fontWeight = FontWeight.Medium, fontSize = 16.sp),
    titleSmall = TextStyle(fontFamily = Inter, fontWeight = FontWeight.Medium, fontSize = 14.sp),
    bodyLarge = TextStyle(fontFamily = Inter, fontWeight = FontWeight.Normal, fontSize = 16.sp, lineHeight = 22.sp),
    bodyMedium = TextStyle(fontFamily = Inter, fontWeight = FontWeight.Normal, fontSize = 14.sp, lineHeight = 20.sp),
    bodySmall = TextStyle(fontFamily = Inter, fontWeight = FontWeight.Normal, fontSize = 12.sp, lineHeight = 16.sp),
    labelLarge = TextStyle(fontFamily = Inter, fontWeight = FontWeight.Medium, fontSize = 14.sp),
    labelMedium = TextStyle(fontFamily = Inter, fontWeight = FontWeight.Medium, fontSize = 12.sp),
    labelSmall = TextStyle(fontFamily = Inter, fontWeight = FontWeight.Medium, fontSize = 11.sp, letterSpacing = 0.6.sp),
)

private val Colors = darkColorScheme(
    primary = Ink.white,
    onPrimary = Ink.black,
    secondary = Ink.secondary,
    onSecondary = Ink.black,
    tertiary = Ink.focus,
    background = Ink.bg,
    onBackground = Ink.text,
    surface = Ink.surface,
    onSurface = Ink.text,
    surfaceVariant = Ink.field,
    onSurfaceVariant = Ink.secondary,
    surfaceContainer = Ink.surface,
    surfaceContainerHigh = Ink.field,
    surfaceContainerHighest = Ink.chip,
    surfaceContainerLow = Ink.elevated,
    surfaceContainerLowest = Ink.bg,
    outline = Ink.line,
    outlineVariant = Ink.line,
    error = Ink.danger,
    onError = Ink.black,
)

@Composable
fun PocketTheme(content: @Composable () -> Unit) {
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val activity = view.context as? Activity ?: return@SideEffect
            val controller = WindowCompat.getInsetsController(activity.window, view)
            controller.isAppearanceLightStatusBars = false
            controller.isAppearanceLightNavigationBars = false
        }
    }
    MaterialTheme(
        colorScheme = Colors,
        typography = Type,
        content = content,
    )
}
