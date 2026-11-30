package com.frament.numera.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val NumeraDarkColors = darkColorScheme(
    primary = Gold,
    onPrimary = OnGold,
    primaryContainer = GoldContainer,
    onPrimaryContainer = Color(0xFFF8E7AE),
    secondary = Blue,
    onSecondary = Color(0xFF002D63),
    secondaryContainer = Color(0xFF1B2D4D),
    onSecondaryContainer = Color(0xFFC6DCFF),
    tertiary = Green,
    onTertiary = Color(0xFF00391C),
    tertiaryContainer = Color(0xFF113A24),
    onTertiaryContainer = Color(0xFFA8F2BE),
    background = Background,
    onBackground = TextPrimary,
    surface = Surface,
    onSurface = TextPrimary,
    surfaceVariant = SurfaceVariant,
    onSurfaceVariant = TextSecondary,
    surfaceContainerLowest = Color(0xFF070A10),
    surfaceContainerLow = SurfaceContainerLow,
    surfaceContainer = SurfaceContainer,
    surfaceContainerHigh = SurfaceContainerHigh,
    surfaceContainerHighest = SurfaceContainerHighest,
    outline = Outline,
    outlineVariant = OutlineVariant,
    error = Red,
    onError = Color(0xFF3B0A0A),
    errorContainer = Color(0xFF4A1414),
    onErrorContainer = Color(0xFFFCA5A5),
    inverseSurface = TextPrimary,
    inverseOnSurface = Background,
)

/** The app is dark-only, like the marketplace it is modelled on. */
@Composable
fun NumeraTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = NumeraDarkColors,
        typography = NumeraTypography,
        content = content,
    )
}
