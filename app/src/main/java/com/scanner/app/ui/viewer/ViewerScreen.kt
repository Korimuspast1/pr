package com.scanner.app.ui.viewer

import android.opengl.GLSurfaceView
import android.view.View
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.scanner.app.domain.Measurement
import com.scanner.app.domain.ViewerMode
import com.scanner.app.renderer.LineRenderer
import com.scanner.app.renderer.ModelViewerRenderer
import com.scanner.app.ui.components.HudChip
import com.scanner.app.ui.components.PillButton
import com.scanner.app.ui.theme.MonoScanPalette
import com.scanner.app.ui.icons.ScanIcons
import kotlin.math.cos
import kotlin.math.sin

@Composable
fun ViewerScreen(
    scanId: String,
    onBack: () -> Unit,
    viewModel: ViewerViewModel = viewModel(),
) {
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    val context = LocalContext.current

    LaunchedEffect(scanId) { viewModel.load(scanId) }

    val renderer = remember { ModelViewerRenderer(context) { _, _ -> } }
    val glSurface = remember {
        GLSurfaceView(context).apply {
            preserveEGLContextOnPause = true
            setEGLContextClientVersion(3)
            setEGLConfigChooser(8, 8, 8, 8, 16, 0)
            setRenderer(renderer)
            renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
            // Compose siblings are composited above this surface.
            setLayerType(android.view.View.LAYER_TYPE_HARDWARE, null)
        }
    }

    DisposableEffect(Unit) {
        glSurface.onResume()
        onDispose { glSurface.onPause() }
    }

    LaunchedEffect(ui.mesh) {
        if (ui.mesh.vertexCount > 0) {
            renderer.setModel(ui.mesh, viewModel.textureCoordinates(), ui.texture)
        }
    }
    LaunchedEffect(ui.mode) { renderer.mode = ui.mode }
    LaunchedEffect(ui.measurements, ui.pendingPoint) {
        val list = ui.measurements + listOfNotNull(
            ui.pendingPoint?.let { com.scanner.app.domain.Measurement(it, it) },
        )
        renderer.overlayLines = LineRenderer.measurementLines(list)
    }

    val bounds = remember(ui.mesh) { viewModel.bounds() }
    val volume = remember(ui.mesh) { viewModel.volume() }

    BackHandler { onBack() }

    Box(modifier = Modifier.fillMaxSize().background(MonoScanPalette.Black)) {
        AndroidView(
            factory = { glSurface },
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(ui.measuring) {
                    detectTapGestures(onTap = { offset ->
                        if (ui.measuring) {
                            val (origin, direction) = renderer.rayAt(
                                offset.x, offset.y, size.width, size.height,
                            )
                            viewModel.onPick(origin, direction)
                        }
                    })
                }
                .pointerInput(ui.joystickMode) {
                    var lastTime = 0L
                    detectDragGestures(
                        onDragStart = { lastTime = System.nanoTime() },
                        onDrag = { change, dragAmount ->
                            change.consume()
                            if (ui.joystickMode) {
                                val now = System.nanoTime()
                                val dt = if (lastTime == 0L) 0.016f else ((now - lastTime) / 1e9f).coerceIn(0.004f, 0.1f)
                                lastTime = now
                                // First-person: drag steers, movement is forward.
                                renderer.yaw -= dragAmount.x * 0.005f
                                val forward = floatArrayOf(
                                    -kotlin.math.sin(renderer.yaw),
                                    0f,
                                    -kotlin.math.cos(renderer.yaw),
                                )
                                val speed = renderer.distance * 1.4f * dt + 0.25f * dt
                                renderer.target = floatArrayOf(
                                    renderer.target[0] + forward[0] * speed,
                                    renderer.target[1],
                                    renderer.target[2] + forward[2] * speed,
                                )
                            } else {
                                renderer.yaw -= dragAmount.x * 0.008f
                                renderer.pitch += dragAmount.y * 0.008f
                            }
                        },
                    )
                }
                .pointerInput(Unit) {
                    detectTransformGestures { _, pan, zoom, _ ->
                        renderer.distance /= zoom
                        if (!ui.joystickMode) {
                            val scale = renderer.distance * 0.0016f
                            val right = floatArrayOf(
                                kotlin.math.cos(renderer.yaw), 0f,
                                -kotlin.math.sin(renderer.yaw),
                            )
                            renderer.target = floatArrayOf(
                                renderer.target[0] - (right[0] * pan.x + 0f * pan.y) * scale,
                                renderer.target[1] + pan.y * scale,
                                renderer.target[2] - (right[2] * pan.x) * scale,
                            )
                        }
                    }
                },
        )

        // Top bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 8.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = MonoScanPalette.TextPrimary)
            }
            Text(
                ui.name.ifBlank { "Model" },
                color = MonoScanPalette.TextPrimary,
                fontSize = 13.sp,
                letterSpacing = 1.sp,
                modifier = Modifier.weight(1f),
            )
            IconButton(onClick = { viewModel.shareAll() }) {
                Icon(Icons.Filled.Share, "Share", tint = MonoScanPalette.TextPrimary)
            }
            IconButton(onClick = { renderer.autoRotate = !renderer.autoRotate }) {
                Icon(Icons.Filled.PlayArrow, "Auto rotate", tint = MonoScanPalette.TextSecondary)
            }
        }

        if (ui.loading) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = MonoScanPalette.Neon, trackColor = MonoScanPalette.Stroke)
            }
        }
        ui.error?.let { error ->
            Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(error, color = MonoScanPalette.TextSecondary, fontSize = 13.sp, textAlign = TextAlign.Center)
                    Spacer(Modifier.height(16.dp))
                    PillButton(label = "Back", onClick = onBack, filled = true)
                }
            }
        }

        // View mode chips
        Column(
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .padding(end = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ViewerMode.entries.forEach { mode ->
                ModeChip(
                    label = mode.label,
                    selected = ui.mode == mode,
                    onClick = { viewModel.setMode(mode) },
                )
            }
        }

        // Bottom bar: measure + stats
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp, vertical = 16.dp),
        ) {
            if (ui.measuring) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(MonoScanPalette.Surface.copy(alpha = 0.92f))
                        .border(1.dp, MonoScanPalette.Neon.copy(alpha = 0.4f), RoundedCornerShape(12.dp))
                        .padding(12.dp),
                ) {
                    Column {
                        val latest = ui.latestMeasurement
                        Text(
                            text = latest?.formatted() ?: if (ui.pendingPoint == null) {
                                "TAP THE FIRST POINT"
                            } else {
                                "TAP THE SECOND POINT"
                            },
                            color = if (latest != null) MonoScanPalette.Neon else MonoScanPalette.TextSecondary,
                            fontSize = 14.sp,
                            letterSpacing = 1.2.sp,
                        )
                        if (ui.measurements.size > 1) {
                            Spacer(Modifier.height(6.dp))
                            ui.measurements.dropLast(1).takeLast(3).forEach { m ->
                                Text(
                                    "· ${m.formatted()}",
                                    color = MonoScanPalette.TextDisabled,
                                    fontSize = 10.sp,
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (bounds != null) {
                        HudChip(
                            "%.2f × %.2f × %.2f m".format(
                                bounds.size[0], bounds.size[1], bounds.size[2],
                            ),
                            color = MonoScanPalette.TextSecondary,
                        )
                        HudChip("%.2f m³".format(volume), color = MonoScanPalette.TextSecondary)
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CircleAction(
                        icon = ScanIcons.Straighten,
                        active = ui.measuring,
                        onClick = { viewModel.setMeasuring(!ui.measuring) },
                    )
                    CircleAction(
                        icon = ScanIcons.SettingsInputAntenna,
                        active = ui.joystickMode,
                        onClick = { viewModel.toggleJoystick() },
                    )
                }
            }
            if (ui.measurements.isNotEmpty() && ui.measuring) {
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PillButton(label = "Undo", onClick = viewModel::deleteLastMeasurement)
                    PillButton(label = "Clear", onClick = viewModel::clearMeasurements)
                }
            }
        }

        // Inline metadata kept out of the main HUD to avoid clutter.
        ui.scan?.let { scan ->
            if (!ui.loading && ui.error == null) {
                Text(
                    text = "${ui.mesh.vertexCount} verts · ${ui.mesh.triangleCount} tris" +
                        ui.artifacts.joinToString(prefix = " · ", separator = " ") { it.format },
                    color = MonoScanPalette.TextDisabled,
                    fontSize = 8.sp,
                    letterSpacing = 0.6.sp,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .statusBarsPadding()
                        .padding(start = 56.dp, top = 14.dp),
                )
            }
        }
    }
}

@Composable
private fun ModeChip(label: String, selected: Boolean, onClick: () -> Unit) {
    Text(
        text = label.uppercase(),
        color = if (selected) MonoScanPalette.Black else MonoScanPalette.TextSecondary,
        fontSize = 9.sp,
        letterSpacing = 1.sp,
        textAlign = TextAlign.Center,
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(if (selected) MonoScanPalette.Neon else MonoScanPalette.Surface.copy(alpha = 0.85f))
            .border(1.dp, if (selected) Color.Transparent else MonoScanPalette.Stroke, RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 8.dp),
    )
}

@Composable
private fun CircleAction(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    active: Boolean,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(48.dp)
            .clip(CircleShape)
            .background(if (active) MonoScanPalette.Neon else MonoScanPalette.Surface.copy(alpha = 0.9f))
            .border(1.dp, if (active) Color.Transparent else MonoScanPalette.Stroke, CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            icon,
            contentDescription = null,
            tint = if (active) MonoScanPalette.Black else MonoScanPalette.TextPrimary,
            modifier = Modifier.size(20.dp),
        )
    }
}
