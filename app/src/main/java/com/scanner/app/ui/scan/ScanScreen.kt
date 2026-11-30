package com.scanner.app.ui.scan

import android.opengl.GLSurfaceView
import android.view.ViewGroup
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.scanner.app.data.SettingsDataStore
import com.scanner.app.renderer.ArSceneRenderer
import com.scanner.app.ui.components.HudChip
import com.scanner.app.ui.components.PillButton
import com.scanner.app.ui.components.ShutterButton
import com.scanner.app.ui.theme.MonoScanPalette
import com.scanner.app.ui.icons.ScanIcons

/**
 * Module A: live AR scanner.
 *
 * Hosts the GLSurfaceView (camera background + radar + preview mesh), the HUD
 * overlay and the record/stop controls. Finalisation progress is shown inline
 * before navigating to the viewer.
 *
 * Threading: ARCore requires `session.update()` exactly once per rendered frame
 * on the GL thread, so [ArSceneRenderer] owns the frame and forwards it through
 * `frameListener`; the depth upload itself happens on a background dispatcher.
 */
@Composable
fun ScanScreen(
    onBack: () -> Unit,
    onFinished: (String) -> Unit,
    viewModel: ScanViewModel = viewModel(),
) {
    val ui by viewModel.ui.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val activity = context as? android.app.Activity
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    var showSettings by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        if (activity != null) viewModel.ensureSession(activity, scope)
    }

    // GLSurfaceView only exposes setRenderer(), so the renderer we build is
    // kept here rather than read back off the view.
    val sceneRenderer = remember(activity) {
        activity?.let { ArSceneRenderer(it) { viewModel.session } }
    }

    val glSurface = remember(activity, sceneRenderer) {
        activity?.let {
            GLSurfaceView(it).apply {
                preserveEGLContextOnPause = true
                setEGLContextClientVersion(3)
                setEGLConfigChooser(8, 8, 8, 8, 16, 0)
                sceneRenderer?.let { renderer -> setRenderer(renderer) }
                renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
            }
        }
    }

    val renderer = sceneRenderer
    DisposableEffect(renderer) {
        renderer?.frameListener = { frame -> viewModel.onFrame(frame) }
        onDispose { if (renderer != null) renderer.frameListener = null }
    }
    LaunchedEffect(ui.previewMesh) { renderer?.setPreviewMesh(ui.previewMesh) }
    LaunchedEffect(ui.radar) { renderer?.setRadar(ui.radar) }
    LaunchedEffect(ui.hud.min.toList(), ui.hud.max.toList()) {
        renderer?.setScanVolume(ui.hud.min, ui.hud.max)
    }
    LaunchedEffect(ui.showRadar) { renderer?.showRadar = ui.showRadar }

    DisposableEffect(lifecycleOwner, glSurface) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> {
                    glSurface?.onResume()
                    viewModel.onResume()
                }
                Lifecycle.Event.ON_PAUSE -> {
                    glSurface?.onPause()
                    viewModel.onPause()
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    BackHandler {
        if (ui.phase == ScanViewModel.Phase.SCANNING) viewModel.cancelScan()
        onBack()
    }

    Box(modifier = Modifier.fillMaxSize().background(MonoScanPalette.Black)) {
        if (glSurface != null) {
            AndroidView(
                factory = { glSurface },
                modifier = Modifier.fillMaxSize(),
                update = { view -> (view.parent as? ViewGroup)?.clipChildren = true },
            )
        }

        // Previously a failed ARCore start left a silent black viewport with no
        // explanation. Anything that prevented the camera from coming up is now
        // stated on screen, with a retry.
        if (ui.phase == ScanViewModel.Phase.ERROR && !ui.error.isNullOrBlank()) {
            ArErrorPanel(
                message = ui.error!!,
                onRetry = {
                    viewModel.resetError()
                    if (activity != null) viewModel.ensureSession(activity, scope)
                },
            )
        }

        if (ui.phase == ScanViewModel.Phase.SCANNING) {
            ScanOverlay(
                hud = ui.hud,
                hint = ui.hint,
                elapsedSeconds = ui.elapsedSeconds,
                showHud = ui.showHud,
                radarPoints = projectRadarPoints(ui.radar.positions),
            )
        }

        // Top bar: back, status, toggles.
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 8.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = {
                if (ui.phase == ScanViewModel.Phase.SCANNING) viewModel.cancelScan()
                onBack()
            }) {
                Icon(
                    Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "Back",
                    tint = MonoScanPalette.TextPrimary,
                )
            }
            HudChip(
                text = when (ui.phase) {
                    ScanViewModel.Phase.SCANNING -> "REC · ${ui.hud.coveragePercent.toInt()}%"
                    ScanViewModel.Phase.FINALIZING -> "PROCESSING"
                    ScanViewModel.Phase.DONE -> "READY"
                    ScanViewModel.Phase.ERROR -> "ERROR"
                    else -> "STANDBY"
                },
                color = when (ui.phase) {
                    ScanViewModel.Phase.SCANNING -> MonoScanPalette.Danger
                    ScanViewModel.Phase.DONE -> MonoScanPalette.Success
                    ScanViewModel.Phase.ERROR -> MonoScanPalette.Danger
                    else -> MonoScanPalette.Neon
                },
            )
            Row {
                IconButton(onClick = { viewModel.toggleRadar() }) {
                    Icon(
                        if (ui.showRadar) ScanIcons.Visibility else ScanIcons.VisibilityOff,
                        contentDescription = "Toggle radar overlay",
                        tint = MonoScanPalette.TextPrimary,
                    )
                }
                IconButton(onClick = { showSettings = true }) {
                    Icon(ScanIcons.Tune, contentDescription = "Scan settings", tint = MonoScanPalette.TextPrimary)
                }
            }
        }

        // Bottom control cluster.
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(bottom = 20.dp, top = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            when (ui.phase) {
                ScanViewModel.Phase.READY, ScanViewModel.Phase.IDLE -> {
                    if (!ui.depthSupported) {
                        Text(
                            "This device reports no depth support.\nScanning falls back to motion-only point accumulation.",
                            color = MonoScanPalette.Warning,
                            fontSize = 11.sp,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(horizontal = 32.dp, vertical = 8.dp),
                        )
                    }
                    PillButton(
                        label = "Start scan",
                        onClick = { viewModel.startScan(ui.quality) },
                        icon = ScanIcons.Bolt,
                        filled = true,
                    )
                }

                ScanViewModel.Phase.SCANNING -> {
                    ShutterButton(recording = true, onClick = {
                        viewModel.stopAndFinalize(
                            formatsMask = 0x1,
                            targetTriangles = 300_000,
                            atlasSize = 2048,
                        )
                    })
                    Spacer(Modifier.height(10.dp))
                    Text(
                        "TAP TO FINISH & EXPORT",
                        color = MonoScanPalette.TextSecondary,
                        fontSize = 9.sp,
                        letterSpacing = 1.6.sp,
                    )
                }

                ScanViewModel.Phase.FINALIZING -> {
                    CircularProgressIndicator(
                        progress = { ui.finalizeFraction },
                        color = MonoScanPalette.Neon,
                        trackColor = MonoScanPalette.Stroke,
                        modifier = Modifier.size(56.dp),
                    )
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = finalizeStageLabel(ui.finalizeStage),
                        color = MonoScanPalette.TextPrimary,
                        fontSize = 12.sp,
                        letterSpacing = 1.4.sp,
                    )
                    Text(
                        text = "${(ui.finalizeFraction * 100).toInt()}%",
                        color = MonoScanPalette.TextSecondary,
                        fontSize = 10.sp,
                    )
                }

                ScanViewModel.Phase.DONE -> {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        PillButton(
                            label = "View model",
                            onClick = { ui.scan?.let { onFinished(it.id) } },
                            icon = Icons.Filled.Check,
                            filled = true,
                        )
                        PillButton(label = "New scan", onClick = onBack, icon = Icons.Filled.Close)
                    }
                }

                ScanViewModel.Phase.ERROR -> {
                    Text(
                        ui.error ?: "Scan failed",
                        color = MonoScanPalette.Danger,
                        fontSize = 12.sp,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(horizontal = 32.dp),
                    )
                    Spacer(Modifier.height(12.dp))
                    PillButton(label = "Close", onClick = onBack, icon = Icons.Filled.Close)
                }
            }
        }

        AnimatedVisibility(
            visible = ui.phase == ScanViewModel.Phase.FINALIZING,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 64.dp),
        ) {
            LinearProgressIndicator(
                progress = { ui.finalizeFraction },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp),
                color = MonoScanPalette.Neon,
                trackColor = MonoScanPalette.Stroke,
            )
        }

        if (showSettings) {
            QualitySheet(
                current = ui.quality,
                onSelect = {
                    viewModel.setQuality(it)
                    showSettings = false
                },
                onDismiss = { showSettings = false },
            )
        }
    }
}

@Composable
private fun QualitySheet(
    current: SettingsDataStore.QualityPreset,
    onSelect: (SettingsDataStore.QualityPreset) -> Unit,
    onDismiss: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.6f))
            .clickable(onClick = onDismiss),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .padding(24.dp)
                .background(MonoScanPalette.Surface, RoundedCornerShape(16.dp))
                .padding(20.dp),
        ) {
            Text("SCAN QUALITY", color = MonoScanPalette.TextPrimary, fontSize = 12.sp, letterSpacing = 2.sp)
            Spacer(Modifier.height(12.dp))
            SettingsDataStore.QualityPreset.entries.forEach { preset ->
                PillButton(
                    label = preset.label,
                    onClick = { onSelect(preset) },
                    filled = preset == current,
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                )
            }
            Spacer(Modifier.height(8.dp))
            PillButton(label = "Done", onClick = onDismiss, filled = true, modifier = Modifier.fillMaxWidth())
        }
    }
}

private fun finalizeStageLabel(stage: Int): String = when (stage) {
    1 -> "EXTRACTING SURFACE"
    2 -> "CLEANING MESH"
    3 -> "OPTIMISING GEOMETRY"
    4 -> "UNWRAPPING UVS"
    5 -> "BAKING TEXTURE"
    6 -> "WRITING FILES"
    7 -> "DONE"
    else -> "PREPARING"
}


/** Shown over the viewport when ARCore could not start. */
@Composable
private fun ArErrorPanel(message: String, onRetry: () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MonoScanPalette.Black.copy(alpha = 0.92f))
            .padding(32.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = "CAMERA UNAVAILABLE",
                color = MonoScanPalette.Danger,
                fontSize = 16.sp,
                letterSpacing = 3.sp,
            )
            Spacer(Modifier.height(12.dp))
            Text(
                text = message,
                color = MonoScanPalette.TextSecondary,
                fontSize = 13.sp,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(20.dp))
            PillButton(label = "Retry", onClick = onRetry)
        }
    }
}
