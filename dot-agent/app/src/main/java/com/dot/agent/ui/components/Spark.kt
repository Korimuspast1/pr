package com.dot.agent.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.dot.agent.ui.theme.BubbleGradient

/**
 * The four-point "spark" — the app mark, the bubble icon and the avatar glyph.
 * Drawn from a Path so it stays crisp at any size and needs no asset.
 */
@Composable
fun Spark(
    modifier: Modifier = Modifier,
    size: Dp = 28.dp,
    brush: Brush = BubbleGradient,
    alpha: Float = 1f,
) {
    val diameter = with(LocalDensity.current) { size.toPx() }
    Canvas(modifier = modifier.size(size)) {
        drawPath(path = sparkPath(diameter), brush = brush, alpha = alpha)
    }
}

private fun sparkPath(px: Float): Path {
    val center = px / 2f
    val radius = px * 0.46f
    val waist = px * 0.11f
    return Path().apply {
        moveTo(center, center - radius)
        quadraticBezierTo(center + waist, center - waist, center + radius, center)
        quadraticBezierTo(center + waist, center + waist, center, center + radius)
        quadraticBezierTo(center - waist, center + waist, center - radius, center)
        quadraticBezierTo(center - waist, center - waist, center, center - radius)
        close()
    }
}

/** Circle with a thin gradient border — the Gemini avatar treatment. */
@Composable
fun GradientRing(
    modifier: Modifier = Modifier,
    size: Dp = 44.dp,
    width: Dp = 2.dp,
    content: @Composable () -> Unit,
) {
    Box(
        modifier = modifier
            .size(size)
            .border(width = width, brush = BubbleGradient, shape = CircleShape),
        contentAlignment = Alignment.Center,
    ) { content() }
}

/** Assistant avatar: black disc, gradient ring, spark inside. */
@Composable
fun AssistantAvatar(modifier: Modifier = Modifier, size: Dp = 40.dp) {
    GradientRing(modifier = modifier, size = size) {
        Box(
            modifier = Modifier
                .size((size - 6.dp).coerceAtLeast(8.dp))
                .background(Color.Black, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Spark(size = (size * 0.42f).coerceAtLeast(10.dp))
        }
    }
}
