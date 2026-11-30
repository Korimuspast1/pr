package com.scanner.app.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.scanner.app.ui.theme.MonoScanPalette
import kotlin.math.cos
import kotlin.math.sin

/**
 * Shared HUD widgets: corner brackets, coverage ring, animated tracking dot,
 * metric tiles and pill buttons. Everything is drawn on a black-to-transparent
 * gradient so it works over any camera frame.
 */

@Composable
fun ScanCorners(modifier: Modifier = Modifier, color: Color = MonoScanPalette.Neon) {
    Canvas(modifier = modifier.fillMaxSize().padding(18.dp)) {
        val length = size.minDimension * 0.08f
        val stroke = 2.dp.toPx()
        val corners = listOf(
            Offset(0f, 0f) to listOf(Offset(length, 0f), Offset(0f, length)),
            Offset(size.width, 0f) to listOf(Offset(size.width - length, 0f), Offset(size.width, length)),
            Offset(0f, size.height) to listOf(Offset(length, size.height), Offset(0f, size.height - length)),
            Offset(size.width, size.height) to
                listOf(Offset(size.width - length, size.height), Offset(size.width, size.height - length)),
        )
        corners.forEach { (origin, endPoints) ->
            endPoints.forEach { end ->
                drawLine(color = color, start = origin, end = end, strokeWidth = stroke, cap = StrokeCap.Square)
            }
        }
    }
}

@Composable
fun CoverageRing(
    coveragePercent: Float,
    modifier: Modifier = Modifier,
    label: String = "COVERAGE",
) {
    val animated by androidx.compose.animation.core.animateFloatAsState(
        targetValue = coveragePercent.coerceIn(0f, 100f),
        animationSpec = tween(400),
        label = "coverage",
    )
    Box(modifier = modifier.size(108.dp), contentAlignment = Alignment.Center) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val stroke = 5.dp.toPx()
            drawArc(
                color = MonoScanPalette.Stroke,
                startAngle = 135f,
                sweepAngle = 270f,
                useCenter = false,
                style = Stroke(stroke, cap = StrokeCap.Round),
            )
            drawArc(
                brush = Brush.sweepGradient(
                    listOf(MonoScanPalette.Neon, Color.White, MonoScanPalette.Neon),
                ),
                startAngle = 135f,
                sweepAngle = 270f * (animated / 100f),
                useCenter = false,
                style = Stroke(stroke, cap = StrokeCap.Round),
            )
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = "${animated.toInt()}%",
                color = MonoScanPalette.TextPrimary,
                fontSize = 22.sp,
                letterSpacing = (-0.5).sp,
            )
            Text(
                text = label,
                color = MonoScanPalette.TextSecondary,
                fontSize = 8.sp,
                letterSpacing = 1.4.sp,
            )
        }
    }
}

@Composable
fun TrackingDot(quality: Float, modifier: Modifier = Modifier) {
    val targetColor = when {
        quality > 0.75f -> MonoScanPalette.Success
        quality > 0.4f -> MonoScanPalette.Warning
        else -> MonoScanPalette.Danger
    }
    val color by animateColorAsState(targetColor, label = "trackingColor")
    val pulse = rememberInfiniteTransition(label = "pulse").animateFloat(
        initialValue = 0.6f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(900), RepeatMode.Reverse),
        label = "pulseAlpha",
    )
    Canvas(modifier = modifier.size(12.dp)) {
        val baseAlpha = if (quality > 0.4f) pulse.value else 1f
        drawCircle(color = color.copy(alpha = baseAlpha * 0.25f), radius = size.minDimension / 2f)
        drawCircle(color = color.copy(alpha = baseAlpha), radius = size.minDimension / 3.6f)
    }
}

@Composable
fun MetricTile(
    value: String,
    label: String,
    modifier: Modifier = Modifier,
    accent: Color = MonoScanPalette.TextPrimary,
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(MonoScanPalette.Surface.copy(alpha = 0.72f))
            .border(1.dp, MonoScanPalette.Stroke, RoundedCornerShape(10.dp))
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Text(text = value, color = accent, fontSize = 15.sp)
        Spacer(Modifier.height(2.dp))
        Text(text = label, color = MonoScanPalette.TextSecondary, fontSize = 8.sp, letterSpacing = 1.2.sp)
    }
}

@Composable
fun HudChip(text: String, color: Color = MonoScanPalette.Neon, modifier: Modifier = Modifier) {
    Text(
        text = text,
        color = color,
        fontSize = 9.sp,
        letterSpacing = 1.4.sp,
        modifier = modifier
            .clip(RoundedCornerShape(4.dp))
            .background(color.copy(alpha = 0.12f))
            .border(1.dp, color.copy(alpha = 0.35f), RoundedCornerShape(4.dp))
            .padding(horizontal = 8.dp, vertical = 3.dp),
    )
}

@Composable
fun PillButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    filled: Boolean = false,
    enabled: Boolean = true,
    color: Color = MonoScanPalette.Neon,
) {
    val background = when {
        !enabled -> MonoScanPalette.SurfaceElevated
        filled -> color
        else -> MonoScanPalette.Surface.copy(alpha = 0.8f)
    }
    val contentColor = when {
        !enabled -> MonoScanPalette.TextDisabled
        filled -> MonoScanPalette.Black
        else -> MonoScanPalette.TextPrimary
    }
    Row(
        modifier = modifier
            .clip(CircleShape)
            .background(background)
            .border(
                BorderStroke(1.dp, if (filled) Color.Transparent else MonoScanPalette.Stroke),
                CircleShape,
            )
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center,
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = contentColor, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
        }
        Text(text = label.uppercase(), color = contentColor, fontSize = 11.sp, letterSpacing = 1.4.sp)
    }
}

@Composable
fun RecordingIndicator(recording: Boolean, elapsedSeconds: Float, modifier: Modifier = Modifier) {
    val alpha = rememberInfiniteTransition(label = "rec").animateFloat(
        initialValue = 0.35f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(700), RepeatMode.Reverse),
        label = "recAlpha",
    )
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(6.dp))
            .background(MonoScanPalette.Black.copy(alpha = 0.55f))
            .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(
                    if (recording) MonoScanPalette.Danger.copy(alpha = alpha.value)
                    else MonoScanPalette.TextDisabled,
                ),
        )
        Spacer(Modifier.width(8.dp))
        val minutes = (elapsedSeconds / 60).toInt()
        val seconds = (elapsedSeconds % 60).toInt()
        Text(
            text = "%02d:%02d".format(minutes, seconds),
            color = MonoScanPalette.TextPrimary,
            fontSize = 12.sp,
            letterSpacing = 1.sp,
        )
    }
}

/** Circular menu button with a radial glow, used for shutter / stop. */
@Composable
fun ShutterButton(
    recording: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val pulse = rememberInfiniteTransition(label = "shutter").animateFloat(
        initialValue = 0.85f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1300), RepeatMode.Reverse),
        label = "shutterPulse",
    )
    Box(
        modifier = modifier.size(84.dp),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            drawCircle(
                brush = Brush.radialGradient(
                    listOf(
                        (if (recording) MonoScanPalette.Danger else MonoScanPalette.Neon)
                            .copy(alpha = 0.30f * pulse.value),
                        Color.Transparent,
                    ),
                ),
                radius = size.minDimension / 2f,
            )
        }
        Box(
            modifier = Modifier
                .size(64.dp)
                .clip(CircleShape)
                .border(2.dp, MonoScanPalette.TextPrimary.copy(alpha = 0.85f), CircleShape)
                .clickable(onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier = Modifier
                    .size(if (recording) 22.dp else 48.dp)
                    .clip(if (recording) RoundedCornerShape(5.dp) else CircleShape)
                    .background(if (recording) MonoScanPalette.Danger else MonoScanPalette.TextPrimary),
            )
        }
    }
}

/** Scan-volume ruler that scales between 0.5 m and 10 m. */
@Composable
fun VolumeScale(sizeMetres: Float, modifier: Modifier = Modifier) {
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = "%.1f m³".format(sizeMetres),
            color = MonoScanPalette.TextSecondary,
            fontSize = 9.sp,
            letterSpacing = 0.8.sp,
        )
        Spacer(Modifier.width(6.dp))
        Canvas(Modifier.width(64.dp).height(6.dp)) {
            drawRoundRect(
                color = MonoScanPalette.Stroke,
                size = Size(size.width, size.height),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(3.dp.toPx()),
            )
            val fraction = (sizeMetres / 40f).coerceIn(0.02f, 1f)
            drawRoundRect(
                color = MonoScanPalette.Neon.copy(alpha = 0.75f),
                size = Size(size.width * fraction, size.height),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(3.dp.toPx()),
            )
        }
    }
}

/** Small polar radar showing points around the device (top-down view). */
@Composable
fun MiniRadar(
    points: List<Offset>,
    headingRadians: Float,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val center = Offset(size.width / 2f, size.height / 2f)
        val radius = size.minDimension / 2f
        for (ring in 1..3) {
            drawCircle(
                color = MonoScanPalette.Stroke,
                radius = radius * ring / 3f,
                center = center,
                style = Stroke(1.dp.toPx()),
            )
        }
        drawLine(
            color = MonoScanPalette.Stroke,
            start = Offset(center.x - radius, center.y),
            end = Offset(center.x + radius, center.y),
            strokeWidth = 1.dp.toPx(),
        )
        drawLine(
            color = MonoScanPalette.Stroke,
            start = Offset(center.x, center.y - radius),
            end = Offset(center.x, center.y + radius),
            strokeWidth = 1.dp.toPx(),
        )
        // Sweep line (rotates with the device heading).
        drawLine(
            color = MonoScanPalette.Neon.copy(alpha = 0.8f),
            start = center,
            end = Offset(
                center.x + cos(headingRadians) * radius,
                center.y + sin(headingRadians) * radius,
            ),
            strokeWidth = 1.5.dp.toPx(),
        )
        points.forEach { point ->
            drawCircle(
                color = MonoScanPalette.Neon.copy(alpha = 0.7f),
                radius = 1.4.dp.toPx(),
                center = Offset(center.x + point.x, center.y + point.y),
            )
        }
    }
}

@Composable
fun EmptyState(
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier,
    action: (@Composable () -> Unit)? = null,
) {
    Column(
        modifier = modifier.fillMaxWidth().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(title, color = MonoScanPalette.TextPrimary, fontSize = 20.sp, textAlign = TextAlign.Center)
        Spacer(Modifier.height(8.dp))
        Text(
            subtitle,
            color = MonoScanPalette.TextSecondary,
            fontSize = 13.sp,
            textAlign = TextAlign.Center,
            lineHeight = 19.sp,
        )
        if (action != null) {
            Spacer(Modifier.height(20.dp))
            action()
        }
    }
}
