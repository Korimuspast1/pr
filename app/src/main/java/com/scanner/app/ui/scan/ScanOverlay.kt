package com.scanner.app.ui.scan

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.scanner.app.domain.HudState
import com.scanner.app.ui.components.CoverageRing
import com.scanner.app.ui.components.HudChip
import com.scanner.app.ui.components.MiniRadar
import com.scanner.app.ui.components.RecordingIndicator
import com.scanner.app.ui.components.ScanCorners
import com.scanner.app.ui.components.TrackingDot
import com.scanner.app.ui.components.VolumeScale
import com.scanner.app.ui.theme.MonoScanPalette
import kotlin.math.cos
import kotlin.math.sin

/**
 * The "LiDAR radar" HUD drawn over the camera feed (Module A.2):
 * coverage ring, tracking indicator, scan volume, live keyframe/point counters,
 * bounding-box dimensions and contextual hints ("Move slower", "Need more light").
 */
@Composable
fun ScanOverlay(
    hud: HudState,
    hint: String?,
    elapsedSeconds: Float,
    showHud: Boolean,
    radarPoints: List<androidx.compose.ui.geometry.Offset>,
    modifier: Modifier = Modifier,
) {
    Box(modifier = modifier.fillMaxSize()) {
        ScanCorners(modifier = Modifier.fillMaxSize())

        // Top gradient for status bar legibility.
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(160.dp)
                .background(
                    Brush.verticalGradient(
                        listOf(MonoScanPalette.Black.copy(alpha = 0.55f), Color.Transparent),
                    ),
                ),
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TrackingDot(quality = hud.trackingQuality)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = hud.trackingLabel,
                        color = MonoScanPalette.TextPrimary,
                        fontSize = 10.sp,
                        letterSpacing = 1.6.sp,
                    )
                }
                RecordingIndicator(recording = true, elapsedSeconds = elapsedSeconds)
            }

            if (showHud) {
                Spacer(Modifier.height(16.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.Top,
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        HudChip("FRAMES ${hud.frameCount}")
                        HudChip("KEYFRAMES ${hud.keyframeCount}")
                        HudChip("POINTS ${formatCount(hud.pointCount)}")
                        HudChip("VOXELS ${formatCount(hud.surfaceVoxels)}")
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        CoverageRing(coveragePercent = hud.coveragePercent)
                        Spacer(Modifier.height(6.dp))
                        VolumeScale(sizeMetres = hud.volumeM3)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = boundingBoxLine(hud),
                            color = MonoScanPalette.TextSecondary,
                            fontSize = 9.sp,
                            letterSpacing = 0.6.sp,
                        )
                    }
                }
            }

            Spacer(Modifier.weight(1f))

            if (hint != null) {
                Text(
                    text = hint.uppercase(),
                    color = MonoScanPalette.Warning,
                    fontSize = 11.sp,
                    letterSpacing = 2.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 12.dp),
                )
            } else {
                Text(
                    text = "SLOW, STEADY SWEEPS · KEEP 0.3–3 M RANGE",
                    color = MonoScanPalette.TextSecondary,
                    fontSize = 9.sp,
                    letterSpacing = 1.6.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                HudChip("DRIFT %.1f°".format(hud.driftDegrees), color = MonoScanPalette.TextSecondary)
                MiniRadar(
                    points = radarPoints,
                    headingRadians = -kotlin.math.PI.toFloat() / 2f,
                    modifier = Modifier.width(74.dp).height(74.dp),
                )
                HudChip(
                    "DEPTH %.0f cm".format(hud.voxelSize * 100f),
                    color = MonoScanPalette.TextSecondary,
                )
            }
        }
    }
}

private fun formatCount(value: Int): String = when {
    value >= 1_000_000 -> "%.1fM".format(value / 1_000_000f)
    value >= 1_000 -> "%.0fk".format(value / 1_000f)
    else -> value.toString()
}

private fun boundingBoxLine(hud: HudState): String {
    if (!hud.hasData) return "VOLUME —"
    val s = hud.boundsSize
    return "%.1f × %.1f × %.1f m".format(s[0], s[1], s[2])
}

/**
 * Projects radar points to a small top-down radar dial. Points behind the
 * camera are folded into the lower half so the dial always shows coverage
 * around the user rather than in front of them only.
 */
fun projectRadarPoints(
    positions: FloatArray,
    maxPoints: Int = 220,
    radiusMetres: Float = 4f,
    sizePx: Float = 74f,
): List<androidx.compose.ui.geometry.Offset> {
    if (positions.isEmpty()) return emptyList()
    val step = (positions.size / 3 / maxPoints).coerceAtLeast(1)
    val out = ArrayList<androidx.compose.ui.geometry.Offset>(maxPoints)
    var i = 0
    val half = sizePx / 2f
    while (i < positions.size / 3 && out.size < maxPoints) {
        val x = positions[i * 3]
        val z = positions[i * 3 + 2]
        val scale = half / radiusMetres
        val px = (x * scale).coerceIn(-half, half)
        val pz = (z * scale).coerceIn(-half, half)
        out.add(androidx.compose.ui.geometry.Offset(px, pz))
        i += step
    }
    return out
}

/** Helper for the Compose preview / instrumentation tests. */
fun demoRadarPoints(): List<androidx.compose.ui.geometry.Offset> = buildList {
    for (i in 0 until 64) {
        val angle = i * 0.098f
        val r = 18f + (i % 13)
        add(androidx.compose.ui.geometry.Offset(cos(angle) * r, sin(angle) * r))
    }
}
