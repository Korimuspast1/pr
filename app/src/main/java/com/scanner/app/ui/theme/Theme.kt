package com.scanner.app.ui.theme

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat

/**
 * Monochrome, dark-first palette with a single neon-cyan accent. The whole app
 * stays black/white except for the scan feedback colour, which keeps the HUD
 * readable over any camera image.
 */
object MonoScanPalette {
    val Black = Color(0xFF050506)
    val Surface = Color(0xFF0C0D0F)
    val SurfaceElevated = Color(0xFF14161A)
    val Stroke = Color(0xFF26292E)
    val TextPrimary = Color(0xFFF2F4F6)
    val TextSecondary = Color(0xFF9BA3AD)
    val TextDisabled = Color(0xFF5A6169)
    val Neon = Color(0xFF4DE8FF)
    val NeonSoft = Color(0x334DE8FF)
    val Warning = Color(0xFFFFB020)
    val Danger = Color(0xFFFF4D5E)
    val Success = Color(0xFF39D98A)
}

private val DarkColors = darkColorScheme(
    primary = MonoScanPalette.Neon,
    onPrimary = MonoScanPalette.Black,
    secondary = MonoScanPalette.TextSecondary,
    onSecondary = MonoScanPalette.Black,
    background = MonoScanPalette.Black,
    onBackground = MonoScanPalette.TextPrimary,
    surface = MonoScanPalette.Surface,
    onSurface = MonoScanPalette.TextPrimary,
    surfaceVariant = MonoScanPalette.SurfaceElevated,
    onSurfaceVariant = MonoScanPalette.TextSecondary,
    outline = MonoScanPalette.Stroke,
    error = MonoScanPalette.Danger,
)

private val LightColors = darkColorScheme(
    // The scanner experience is intentionally dark; the light theme only keeps
    // the contrast of the text fields usable for accessibility testing.
    primary = Color(0xFF007D8F),
    onPrimary = Color.White,
    background = Color(0xFFF6F7F8),
    onBackground = Color(0xFF101214),
    surface = Color.White,
    onSurface = Color(0xFF101214),
    outline = Color(0xFFD6D9DD),
    error = MonoScanPalette.Danger,
)

private val MonoTypography = Typography(
    displayLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Light,
        fontSize = 56.sp,
        letterSpacing = (-1).sp,
    ),
    headlineMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 28.sp,
        letterSpacing = 0.sp,
    ),
    titleLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 20.sp,
    ),
    bodyLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 16.sp,
        lineHeight = 22.sp,
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 20.sp,
    ),
    labelLarge = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        letterSpacing = 1.6.sp,
    ),
    labelSmall = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.Normal,
        fontSize = 10.sp,
        letterSpacing = 1.2.sp,
    ),
)

@Composable
fun MonoScanTheme(useDarkTheme: Boolean = true, content: @Composable () -> Unit) {
    val colors = if (useDarkTheme) DarkColors else LightColors
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window ?: return@SideEffect
            window.statusBarColor = android.graphics.Color.TRANSPARENT
            window.navigationBarColor = MonoScanPalette.Black.toArgb()
            WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = !useDarkTheme
                isAppearanceLightNavigationBars = !useDarkTheme
            }
        }
    }
    MaterialTheme(colorScheme = colors, typography = MonoTypography, content = content)
}

@Composable
fun scannerIsSystemDark(): Boolean = isSystemInDarkTheme()
