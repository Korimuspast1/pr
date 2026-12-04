package com.dot.agent.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

// ---------------------------------------------------------------- palette
//
// Modelled on the Gemini app in its "true black" dark theme (2025→2026):
// a pure black canvas, charcoal cards, white type, and the blue→purple→pink
// gradient reserved for the spark / accents.

val Ink = Color(0xFF000000)
val SurfaceDim = Color(0xFF101012)
val Surface = Color(0xFF1A1A1C)
val SurfaceHigh = Color(0xFF26262A)
val SurfaceStroke = Color(0xFF33343A)
val TextPrimary = Color(0xFFF2F2F5)
val TextMuted = Color(0xFF9AA0A6)
val AccentBlue = Color(0xFFA8C7FA)
val AccentInk = Color(0xFF0B1A33)

val GeminiBlue = Color(0xFF4285F4)
val GeminiPurple = Color(0xFF9B72CB)
val GeminiPink = Color(0xFFD96570)
val GeminiTeal = Color(0xFF46B5A0)

val SparkGradient = Brush.linearGradient(listOf(GeminiBlue, GeminiPurple, GeminiPink))
val SparkGradientSoft = Brush.linearGradient(
    listOf(GeminiBlue.copy(alpha = 0.22f), GeminiPurple.copy(alpha = 0.18f), GeminiPink.copy(alpha = 0.16f)),
)
val BubbleGradient = Brush.linearGradient(listOf(GeminiBlue, GeminiPurple, GeminiPink))

private val DarkScheme = darkColorScheme(
    primary = AccentBlue,
    onPrimary = AccentInk,
    primaryContainer = Color(0xFF1D3A63),
    onPrimaryContainer = Color(0xFFD7E3FF),
    secondary = GeminiPurple,
    onSecondary = Color.White,
    tertiary = GeminiPink,
    onTertiary = Color.White,
    background = Ink,
    onBackground = TextPrimary,
    surface = Surface,
    onSurface = TextPrimary,
    surfaceVariant = SurfaceHigh,
    onSurfaceVariant = TextMuted,
    surfaceContainer = Surface,
    surfaceContainerHigh = SurfaceHigh,
    surfaceContainerHighest = SurfaceHigh,
    outline = SurfaceStroke,
    outlineVariant = Color(0xFF2A2B30),
    error = GeminiPink,
    onError = Color.White,
)

private val LightScheme = lightColorScheme(
    primary = Color(0xFF1B62D6),
    onPrimary = Color.White,
    background = Color(0xFFFBFBFD),
    onBackground = Color(0xFF16171A),
    surface = Color.White,
    onSurface = Color(0xFF16171A),
    surfaceVariant = Color(0xFFF1F1F4),
    onSurfaceVariant = Color(0xFF5B6069),
    outline = Color(0xFFD5D6DB),
)

val DotTypography = Typography(
    headlineLarge = TextStyle(fontSize = 30.sp, fontWeight = FontWeight.SemiBold, lineHeight = 34.sp),
    headlineMedium = TextStyle(fontSize = 26.sp, fontWeight = FontWeight.SemiBold, lineHeight = 31.sp),
    titleLarge = TextStyle(fontSize = 21.sp, fontWeight = FontWeight.SemiBold, lineHeight = 26.sp),
    titleMedium = TextStyle(fontSize = 17.sp, fontWeight = FontWeight.Medium, lineHeight = 22.sp),
    bodyLarge = TextStyle(fontSize = 16.sp, lineHeight = 23.sp),
    bodyMedium = TextStyle(fontSize = 14.5.sp, lineHeight = 21.sp),
    labelLarge = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.Medium),
    labelMedium = TextStyle(fontSize = 12.5.sp, fontWeight = FontWeight.Medium),
)

/**
 * Dot is a dark-only app by design (it mirrors the Gemini look), but the scheme
 * is picked through [isSystemInDarkTheme] so a future light mode is one line.
 */
@Composable
fun DotTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkScheme else LightScheme,
        typography = DotTypography,
        content = content,
    )
}