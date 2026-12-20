package com.phoneagent.app.ui.theme

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat

private val Accent = Color(0xFF4DE8FF)
private val AccentDim = Color(0xFF1E6E7C)
private val Background = Color(0xFF0B0D10)
private val Surface = Color(0xFF14181E)
private val SurfaceVariant = Color(0xFF1C2129)

private val DarkScheme = darkColorScheme(
    primary = Accent,
    onPrimary = Color(0xFF00232B),
    primaryContainer = AccentDim,
    onPrimaryContainer = Color(0xFFD6F6FF),
    secondary = Color(0xFF9CB3C9),
    onSecondary = Color(0xFF0E1A24),
    background = Background,
    onBackground = Color(0xFFE4E8EE),
    surface = Surface,
    onSurface = Color(0xFFE4E8EE),
    surfaceVariant = SurfaceVariant,
    onSurfaceVariant = Color(0xFFB6BFCC),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
)

private val LightScheme = lightColorScheme(
    primary = Color(0xFF006A7C),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFB3EBF7),
    onPrimaryContainer = Color(0xFF001F26),
    secondary = Color(0xFF4A6272),
    background = Color(0xFFF7FAFD),
    onBackground = Color(0xFF171C21),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF171C21),
    surfaceVariant = Color(0xFFDDE3EB),
    onSurfaceVariant = Color(0xFF41484F),
)

@Composable
fun PhoneAgentTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val scheme = if (darkTheme) DarkScheme else LightScheme
    val view = LocalView.current
    if (!view.isInEditMode) {
        val context = LocalContext.current
        SideEffect {
            val window = (context as? Activity)?.window ?: return@SideEffect
            window.statusBarColor = scheme.background.toArgb()
            window.navigationBarColor = scheme.background.toArgb()
            WindowCompat.getInsetsController(window, view).isAppearanceLightStatusBars = !darkTheme
        }
    }
    MaterialTheme(colorScheme = scheme, content = content)
}
