package com.dotsagent.ai.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

object Gemini2026Colors {
    val BgPureBlack = Color(0xFF000000)
    val BgElevated = Color(0xFF101217)
    val BgSheet = Color(0xFF14151B)
    val PillSurface = Color(0xFF1B1C22)
    val PillTopHighlight = Color(0xFF313440)
    val PillBottomEdge = Color(0xFF16171C)
    val CardSurface = Color(0xFF181A21)
    val CardBorder = Color(0xFF262934)
    val DrawerActivePill = Color(0xFF1C1D23)

    val TextPrimary = Color(0xFFF3F4F8)
    val TextSecondary = Color(0xFF9AA0AE)
    val TextMuted = Color(0xFF676D7C)

    val MicButtonContainer = Color(0xFF233046)
    val MicIconBlue = Color(0xFF8AB4F8)
    val LiveButtonContainer = Color(0xFF1F3778)
    val LiveButtonActive = Color(0xFF2D56C8)

    val SparkleBlue = Color(0xFF4285F4)
    val SparkleViolet = Color(0xFF8E5CF7)
    val SparkleCoral = Color(0xFFEA4335)
    val SparkleGold = Color(0xFFFBBC04)
    val SparkleGreen = Color(0xFF34A853)

    val OverlayAuraBlue = Color(0xFF2563EB)
    val OverlayAuraViolet = Color(0xFF6D28D9)
    val DangerStop = Color(0xFFEF4444)
    val SuccessMint = Color(0xFF34D399)
}

private val Gemini2026ColorScheme = darkColorScheme(
    primary = Gemini2026Colors.MicIconBlue,
    onPrimary = Color(0xFF061633),
    primaryContainer = Gemini2026Colors.LiveButtonContainer,
    onPrimaryContainer = Color(0xFFD9E6FF),
    secondary = Gemini2026Colors.SparkleViolet,
    background = Gemini2026Colors.BgPureBlack,
    onBackground = Gemini2026Colors.TextPrimary,
    surface = Gemini2026Colors.BgElevated,
    onSurface = Gemini2026Colors.TextPrimary,
    surfaceVariant = Gemini2026Colors.CardSurface,
    onSurfaceVariant = Gemini2026Colors.TextSecondary,
    outline = Gemini2026Colors.CardBorder,
    error = Gemini2026Colors.DangerStop,
)

private val Gemini2026Typography = Typography(
    headlineMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 29.sp,
        lineHeight = 36.sp,
        letterSpacing = (-0.3).sp,
    ),
    titleLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 20.sp,
        lineHeight = 26.sp,
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 16.sp,
        lineHeight = 22.sp,
    ),
    bodyLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 16.sp,
        lineHeight = 23.sp,
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 20.sp,
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp,
    ),
)

@Composable
fun Gemini2026Theme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = Gemini2026ColorScheme,
        typography = Gemini2026Typography,
        content = content,
    )
}
