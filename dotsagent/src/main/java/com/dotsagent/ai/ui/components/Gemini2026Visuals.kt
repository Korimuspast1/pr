package com.dotsagent.ai.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.dotsagent.ai.ui.theme.Gemini2026Colors
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * 2026 Gemini UI Star-Matrix Pulsing Backdrop:
 * Pure black top fading into an animated pulsing 4-point star dot grid in cobalt/violet
 * (or moody slate gray when Incognito mode is enabled).
 */
@Composable
fun GeminiStarMatrixBackdrop(
    isBusyOrListening: Boolean,
    incognitoMode: Boolean,
    modifier: Modifier = Modifier,
) {
    val transition = rememberInfiniteTransition(label = "gemini_2026_backdrop")
    val pulse by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(
                durationMillis = if (isBusyOrListening) 1650 else 3800,
                easing = FastOutSlowInEasing
            ),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulse"
    )

    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = (2f * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 7000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "phase"
    )

    Canvas(modifier = modifier.fillMaxSize()) {
        drawRect(Gemini2026Colors.BgPureBlack)

        val w = size.width
        val h = size.height
        val glowTop = h * (if (isBusyOrListening) 0.34f else 0.45f)

        val primaryGlow = if (incognitoMode) {
            Color(0xFF3E4251)
        } else {
            Color(0xFF2855FF)
        }
        val secondaryGlow = if (incognitoMode) {
            Color(0xFF272A35)
        } else {
            Color(0xFF8B3DFF)
        }

        // Smooth ambient radial washes at bottom
        drawRect(
            brush = Brush.verticalGradient(
                colors = listOf(
                    Color.Transparent,
                    secondaryGlow.copy(alpha = 0.14f + 0.10f * pulse),
                    primaryGlow.copy(alpha = 0.28f + 0.14f * pulse),
                ),
                startY = glowTop,
                endY = h
            )
        )

        // 2026 Diagonal 4-point Star Matrix Pattern
        val stepPx = 19.dp.toPx().coerceAtLeast(18f)
        val starPath = Path()
        var rowIdx = 0
        var y = glowTop
        while (y < h) {
            val vProgress = ((y - glowTop) / (h - glowTop).coerceAtLeast(1f)).coerceIn(0f, 1f)
            val rowOffset = if (rowIdx % 2 == 1) stepPx * 0.5f else 0f
            var x = rowOffset
            while (x < w) {
                val wave = 0.5f + 0.5f * sin(phase + (x / w) * 4.2f + (y / h) * 3.5f)
                val alpha = (vProgress * vProgress * (0.20f + 0.45f * wave + 0.18f * pulse))
                    .coerceIn(0f, 0.78f)

                if (alpha > 0.04f) {
                    val r = stepPx * (0.16f + 0.15f * vProgress * wave)
                    val inner = r * 0.32f
                    starPath.reset()
                    starPath.moveTo(x, y - r)
                    starPath.lineTo(x + inner, y - inner)
                    starPath.lineTo(x + r, y)
                    starPath.lineTo(x + inner, y + inner)
                    starPath.lineTo(x, y + r)
                    starPath.lineTo(x - inner, y + inner)
                    starPath.lineTo(x - r, y)
                    starPath.lineTo(x - inner, y - inner)
                    starPath.close()

                    val c = if (incognitoMode) {
                        Color(0xFF8D93A6).copy(alpha = alpha * 0.65f)
                    } else {
                        val mix = ((x / w) * 0.65f + (1f - vProgress) * 0.35f).coerceIn(0f, 1f)
                        lerpColor(Color(0xFFA855F7), Color(0xFF4D8BFF), mix).copy(alpha = alpha)
                    }
                    drawPath(starPath, color = c)
                }
                x += stepPx
            }
            y += stepPx * 0.86f
            rowIdx++
        }
    }
}

private fun lerpColor(a: Color, b: Color, t: Float): Color {
    return Color(
        red = a.red + (b.red - a.red) * t,
        green = a.green + (b.green - a.green) * t,
        blue = a.blue + (b.blue - a.blue) * t,
        alpha = 1f,
    )
}

/**
 * 2026 4-Color Neural Sparkle Emblem
 */
@Composable
fun GeminiSparkleLogo(
    size: Dp = 44.dp,
    animateSpin: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val transition = rememberInfiniteTransition(label = "sparkle_anim")
    val spinDeg by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 3600, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "spin"
    )
    val breathe by transition.animateFloat(
        initialValue = 0.94f,
        targetValue = 1.07f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1500, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "breathe"
    )

    Canvas(
        modifier = modifier
            .size(size)
            .scale(if (animateSpin) breathe else 1f)
            .rotate(if (animateSpin) spinDeg else 0f)
    ) {
        val cx = this.size.width / 2f
        val cy = this.size.height / 2f
        val r = this.size.minDimension * 0.48f
        val ctrl = r * 0.16f

        val path = Path().apply {
            moveTo(cx, cy - r)
            quadraticTo(cx + ctrl, cy - ctrl, cx + r, cy)
            quadraticTo(cx + ctrl, cy + ctrl, cx, cy + r)
            quadraticTo(cx - ctrl, cy + ctrl, cx - r, cy)
            quadraticTo(cx - ctrl, cy - ctrl, cx, cy - r)
            close()
        }

        drawPath(
            path = path,
            brush = Brush.linearGradient(
                colors = listOf(
                    Gemini2026Colors.SparkleCoral,
                    Gemini2026Colors.SparkleGold,
                    Gemini2026Colors.SparkleGreen,
                    Gemini2026Colors.SparkleBlue,
                    Gemini2026Colors.SparkleViolet,
                ),
                start = Offset(cx - r, cy - r),
                end = Offset(cx + r, cy + r)
            )
        )
    }
}

@Composable
fun MenuTwoLineIcon(
    tint: Color = Gemini2026Colors.TextPrimary,
    size: Dp = 22.dp,
) {
    Canvas(modifier = Modifier.size(size)) {
        val sw = 2.1.dp.toPx()
        val y1 = this.size.height * 0.36f
        val y2 = this.size.height * 0.64f
        drawLine(
            color = tint,
            start = Offset(this.size.width * 0.14f, y1),
            end = Offset(this.size.width * 0.86f, y1),
            strokeWidth = sw,
            cap = StrokeCap.Round
        )
        drawLine(
            color = tint,
            start = Offset(this.size.width * 0.14f, y2),
            end = Offset(this.size.width * 0.86f, y2),
            strokeWidth = sw,
            cap = StrokeCap.Round
        )
    }
}

@Composable
fun NewTaskDashedIcon(
    tint: Color = Gemini2026Colors.TextPrimary,
    size: Dp = 23.dp,
) {
    Canvas(modifier = Modifier.size(size)) {
        val sw = 1.8.dp.toPx()
        val r = this.size.minDimension * 0.40f
        val cx = this.size.width / 2f
        val cy = this.size.height / 2f
        // Dashed arc dots around bottom-left + sleek pen stroke top-right (2026 Gemini top-right icon)
        for (deg in 95..345 step 36) {
            val rad = deg * (PI / 180.0)
            val px = cx + (r * cos(rad)).toFloat()
            val py = cy + (r * sin(rad)).toFloat()
            drawCircle(color = tint, radius = sw * 0.62f, center = Offset(px, py))
        }
        drawLine(
            color = tint,
            start = Offset(cx - r * 0.15f, cy + r * 0.15f),
            end = Offset(cx + r * 0.78f, cy - r * 0.78f),
            strokeWidth = sw,
            cap = StrokeCap.Round
        )
    }
}

@Composable
fun SlidersTuneIcon(
    tint: Color = Gemini2026Colors.TextSecondary,
    size: Dp = 20.dp,
) {
    Canvas(modifier = Modifier.size(size)) {
        val sw = 1.8.dp.toPx()
        val w = this.size.width
        val h = this.size.height
        val yTop = h * 0.33f
        val yBot = h * 0.68f
        drawLine(tint, Offset(w * 0.15f, yTop), Offset(w * 0.85f, yTop), sw, StrokeCap.Round)
        drawCircle(Gemini2026Colors.PillSurface, radius = 3.2.dp.toPx(), center = Offset(w * 0.35f, yTop))
        drawCircle(tint, radius = 3.2.dp.toPx(), center = Offset(w * 0.35f, yTop), style = Stroke(sw))

        drawLine(tint, Offset(w * 0.15f, yBot), Offset(w * 0.85f, yBot), sw, StrokeCap.Round)
        drawCircle(Gemini2026Colors.PillSurface, radius = 3.2.dp.toPx(), center = Offset(w * 0.66f, yBot))
        drawCircle(tint, radius = 3.2.dp.toPx(), center = Offset(w * 0.66f, yBot), style = Stroke(sw))
    }
}

@Composable
fun MicCapsuleIcon(
    tint: Color = Gemini2026Colors.MicIconBlue,
    size: Dp = 20.dp,
) {
    Canvas(modifier = Modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val sw = 1.85.dp.toPx()
        val capW = w * 0.30f
        val capH = h * 0.48f
        drawRoundRect(
            color = tint,
            topLeft = Offset((w - capW) / 2f, h * 0.10f),
            size = Size(capW, capH),
            cornerRadius = CornerRadius(capW / 2f, capW / 2f)
        )
        drawArc(
            color = tint,
            startAngle = 0f,
            sweepAngle = 180f,
            useCenter = false,
            topLeft = Offset(w * 0.23f, h * 0.24f),
            size = Size(w * 0.54f, h * 0.48f),
            style = Stroke(width = sw, cap = StrokeCap.Round)
        )
        drawLine(
            color = tint,
            start = Offset(w * 0.5f, h * 0.72f),
            end = Offset(w * 0.5f, h * 0.88f),
            strokeWidth = sw,
            cap = StrokeCap.Round
        )
    }
}

@Composable
fun LiveWaveformSparkleIcon(
    tint: Color = Color(0xFFDCE8FF),
    size: Dp = 20.dp,
) {
    Canvas(modifier = Modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val sw = 2.0.dp.toPx()
        drawLine(tint, Offset(w * 0.22f, h * 0.36f), Offset(w * 0.22f, h * 0.72f), sw, StrokeCap.Round)
        drawLine(tint, Offset(w * 0.46f, h * 0.20f), Offset(w * 0.46f, h * 0.84f), sw, StrokeCap.Round)
        drawLine(tint, Offset(w * 0.70f, h * 0.44f), Offset(w * 0.70f, h * 0.72f), sw, StrokeCap.Round)

        // Small 4-point sparkle top-right (exact 2026 Gemini Live icon!)
        val sx = w * 0.76f
        val sy = h * 0.23f
        val sr = w * 0.17f
        val p = Path().apply {
            moveTo(sx, sy - sr)
            lineTo(sx + sr * 0.28f, sy - sr * 0.28f)
            lineTo(sx + sr, sy)
            lineTo(sx + sr * 0.28f, sy + sr * 0.28f)
            lineTo(sx, sy + sr)
            lineTo(sx - sr * 0.28f, sy + sr * 0.28f)
            lineTo(sx - sr, sy)
            lineTo(sx - sr * 0.28f, sy - sr * 0.28f)
            close()
        }
        drawPath(p, color = tint)
    }
}

/**
 * 2026 Neural Expressive Shaded Input Pill:
 * Matches the October 2026 Gemini UI 2.0 composer bar with `+`, tune icon, text box,
 * circular Mic button, and circular Run / Stop button.
 */
@Composable
fun Gemini2026ComposerPill(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    isListening: Boolean,
    isBusy: Boolean,
    onPlusClick: () -> Unit,
    onTuneClick: (() -> Unit)? = null,
    onMicClick: () -> Unit,
    onSubmitOrStopClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val pillShape = RoundedCornerShape(34.dp)
    val borderBrush = Brush.verticalGradient(
        colors = listOf(
            if (isListening) Gemini2026Colors.SparkleBlue else Gemini2026Colors.PillTopHighlight,
            Gemini2026Colors.PillBottomEdge,
        )
    )

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 62.dp)
            .clip(pillShape)
            .background(Gemini2026Colors.PillSurface)
            .border(width = 1.dp, brush = borderBrush, shape = pillShape)
            .padding(horizontal = 10.dp, vertical = 8.dp)
    ) {
        // "+" button
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(40.dp)
                .clip(CircleShape)
                .clickable(onClick = onPlusClick)
        ) {
            Text(
                text = "+",
                color = Gemini2026Colors.TextPrimary,
                fontSize = 25.sp,
            )
        }

        if (onTuneClick != null) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .clickable(onClick = onTuneClick)
            ) {
                SlidersTuneIcon()
            }
            Spacer(modifier = Modifier.width(4.dp))
        } else {
            Spacer(modifier = Modifier.width(6.dp))
        }

        // Input field
        Box(
            contentAlignment = Alignment.CenterStart,
            modifier = Modifier
                .weight(1f)
                .padding(vertical = 4.dp)
        ) {
            if (value.isEmpty()) {
                Text(
                    text = if (isListening) "Говорите…" else placeholder,
                    color = if (isListening) Gemini2026Colors.MicIconBlue else Gemini2026Colors.TextSecondary,
                    fontSize = 15.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                textStyle = TextStyle(
                    color = Gemini2026Colors.TextPrimary,
                    fontSize = 16.sp,
                    lineHeight = 22.sp,
                ),
                cursorBrush = SolidColor(Gemini2026Colors.MicIconBlue),
                maxLines = 4,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(
                    onSend = {
                        if (value.isNotBlank()) onSubmitOrStopClick()
                    }
                ),
                modifier = Modifier.fillMaxWidth()
            )
        }

        Spacer(modifier = Modifier.width(6.dp))

        // Circular Mic Button (2026 tinted slate-blue circle)
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(42.dp)
                .clip(CircleShape)
                .background(
                    if (isListening) Gemini2026Colors.SparkleBlue.copy(alpha = 0.32f)
                    else Gemini2026Colors.MicButtonContainer
                )
                .border(
                    width = if (isListening) 1.5.dp else 0.dp,
                    color = if (isListening) Gemini2026Colors.MicIconBlue else Color.Transparent,
                    shape = CircleShape
                )
                .clickable(onClick = onMicClick)
        ) {
            MicCapsuleIcon(
                tint = if (isListening) Color.White else Gemini2026Colors.MicIconBlue
            )
        }

        Spacer(modifier = Modifier.width(8.dp))

        // Circular Run / Send / Stop Button
        val hasText = value.trim().isNotEmpty()
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(44.dp)
                .clip(CircleShape)
                .background(
                    when {
                        isBusy && !hasText -> Gemini2026Colors.DangerStop.copy(alpha = 0.90f)
                        hasText -> Gemini2026Colors.LiveButtonActive
                        else -> Gemini2026Colors.LiveButtonContainer
                    }
                )
                .clickable(onClick = onSubmitOrStopClick)
        ) {
            when {
                isBusy && !hasText -> {
                    // Stop square
                    Box(
                        modifier = Modifier
                            .size(14.dp)
                            .clip(RoundedCornerShape(3.dp))
                            .background(Color.White)
                    )
                }
                hasText -> {
                    Text(
                        text = "↑",
                        color = Color.White,
                        fontSize = 20.sp,
                    )
                }
                else -> {
                    LiveWaveformSparkleIcon()
                }
            }
        }
    }
}
