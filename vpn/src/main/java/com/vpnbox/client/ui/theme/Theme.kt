package com.vpnbox.client.ui.theme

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

/** Dark-first palette tuned for a proxy/VPN console: black surfaces, neon-cyan accent. */
object VpnBoxPalette {
    val Black = Color(0xFF050507)
    val Surface = Color(0xFF0B0C0F)
    val SurfaceElevated = Color(0xFF14161B)
    val Stroke = Color(0xFF26292F)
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
    primary = VpnBoxPalette.Neon,
    onPrimary = VpnBoxPalette.Black,
    secondary = VpnBoxPalette.TextSecondary,
    onSecondary = VpnBoxPalette.Black,
    background = VpnBoxPalette.Black,
    onBackground = VpnBoxPalette.TextPrimary,
    surface = VpnBoxPalette.Surface,
    onSurface = VpnBoxPalette.TextPrimary,
    surfaceVariant = VpnBoxPalette.SurfaceElevated,
    onSurfaceVariant = VpnBoxPalette.TextSecondary,
    outline = VpnBoxPalette.Stroke,
    error = VpnBoxPalette.Danger,
)

private val VpnBoxTypography = Typography(
    titleLarge = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Medium, fontSize = 20.sp),
    titleMedium = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Medium, fontSize = 16.sp),
    bodyLarge = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Normal, fontSize = 16.sp, lineHeight = 22.sp),
    bodyMedium = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.Normal, fontSize = 14.sp, lineHeight = 20.sp),
    labelLarge = TextStyle(fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Medium, fontSize = 12.sp, letterSpacing = 1.6.sp),
    labelSmall = TextStyle(fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Normal, fontSize = 10.sp, letterSpacing = 1.2.sp),
)

@Composable
fun VpnBoxTheme(useDarkTheme: Boolean = true, content: @Composable () -> Unit) {
    val colors = if (useDarkTheme) DarkColors else DarkColors
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window ?: return@SideEffect
            window.statusBarColor = android.graphics.Color.TRANSPARENT
            window.navigationBarColor = VpnBoxPalette.Black.toArgb()
            WindowCompat.getInsetsController(window, view).apply {
                isAppearanceLightStatusBars = !useDarkTheme
                isAppearanceLightNavigationBars = !useDarkTheme
            }
        }
    }
    MaterialTheme(colorScheme = colors, typography = VpnBoxTypography, content = content)
}
