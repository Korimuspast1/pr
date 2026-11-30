package com.scanner.app.ui.scan

import android.app.Application
import android.os.SystemClock
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.google.ar.core.Frame
import com.google.ar.core.Session
import com.scanner.app.ar.ArSessionManager
import com.scanner.app.core.ArCoreController
import com.scanner.app.ar.FrameDiagnostics
import com.scanner.app.ar.ScanController
import com.scanner.app.data.ScanEntity
import com.scanner.app.data.ScanRepository
import com.scanner.app.data.ScanStatus
import com.scanner.app.data.SettingsDataStore
import com.scanner.app.domain.ExportModelUseCase
import com.scanner.app.domain.HudState
import com.scanner.app.domain.MeshGeometry
import com.scanner.app.domain.RadarCloud
import com.scanner.app.domain.ScanEnvironmentUseCase
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * State machine for the scanning screen.
 *
 * Frame flow: GL thread -> [onFrame] (throttled by the render loop) -> native
 * worker (single dispatcher inside [ScanEnvironmentUseCase]) ->
 * [UiState.hud] / preview mesh / radar flows -> Compose HUD + renderer.
 */
class ScanViewModel(application: Application) : AndroidViewModel(application) {

    enum class Phase { IDLE, READY, SCANNING, FINALIZING, DONE, ERROR }

    data class UiState(
        val phase: Phase = Phase.IDLE,
        val hud: HudState = HudState(),
        val hint: String? = null,
        val error: String? = null,
        val depthSupported: Boolean = true,
        val showHud: Boolean = true,
        val showRadar: Boolean = true,
        val elapsedSeconds: Float = 0f,
        val previewMesh: MeshGeometry = MeshGeometry.EMPTY,
        val radar: RadarCloud = RadarCloud.EMPTY,
        val finalizeStage: Int = 0,
        val finalizeFraction: Float = 0f,
        val scan: ScanEntity? = null,
        val quality: SettingsDataStore.QualityPreset = SettingsDataStore.QualityPreset.BALANCED,
    )

    private val repository = ScanRepository(application)
    private val settings = SettingsDataStore(application)
    private val scanUseCase = ScanEnvironmentUseCase(repository, settings)
    private val exportUseCase = ExportModelUseCase(application, repository)

    private val _ui = MutableStateFlow(UiState())
    val ui: StateFlow<UiState> = _ui.asStateFlow()

    /** Created lazily on the UI thread so the sensor callback can be installed. */
    init {
        viewModelScope.launch {
            settings.settings.collect { current ->
                _ui.value = _ui.value.copy(
                    quality = current.quality,
                    showHud = current.showHud,
                    showRadar = current.showRadar,
                )
            }
        }
    }

    /**
     * The IMU callback that gets handed to the shared [ArCoreController] the
     * first time a session is created.
     */
    private val imuSink: (FloatArray, FloatArray, Long) -> Unit = { gyro, accel, timestampNs ->
        viewModelScope.launch {
            scanUseCase.pushImu(timestampNs / 1e9, gyro, accel)
        }
    }

    private var scanController: ScanController? = null
    private var frameBusy = false
    private var colorTick = 0
    private var consecutiveFrameFailures = 0
    private var finalizeJob: Job? = null

    val session: Session? get() = ArCoreController.currentSession
    val isTrackingSupported: Boolean get() = ArCoreController.capabilities?.depthSupported ?: true

    /**
     * Creates the ARCore session (once) and installs the frame pipeline.
     * Safe to call from a LaunchedEffect on every composition.
     */
    fun ensureSession(activity: android.app.Activity, scope: kotlinx.coroutines.CoroutineScope) {
        if (scanController == null) {
            scanController = ScanController(scope = scope, onFrameReady = {})
        }
        if (ArCoreController.isReady || _ui.value.phase == Phase.ERROR) return

        ArCoreController.refreshAvailability(activity)
        if (ArCoreController.availability == ArCoreController.Availability.NEEDS_INSTALL) {
            // Triggers the Play Store flow; the activity is recreated on return.
            ArCoreController.requestInstall(activity)
        }
        if (ArCoreController.availability == ArCoreController.Availability.UNSUPPORTED_DEVICE) {
            _ui.value = _ui.value.copy(
                phase = Phase.ERROR,
                error = "This device is not on the ARCore supported list",
            )
            return
        }

        try {
            ArCoreController.createSession(activity, imuSink)
            ArCoreController.onResume()
            _ui.value = _ui.value.copy(
                phase = Phase.READY,
                depthSupported = ArCoreController.capabilities?.depthSupported ?: false,
                error = null,
            )
        } catch (e: Exception) {
            _ui.value = _ui.value.copy(
                phase = Phase.ERROR,
                error = ArCoreController.describe(e),
            )
        }
    }

    /**
     * Human-readable reason a start/frame operation failed.
     *
     * `Throwable` rather than `Exception` on purpose — the interesting failures
     * here are `OutOfMemoryError` (native volume too large) and
     * `UnsatisfiedLinkError` (native library mismatch), both of which are
     * `Error`s and used to bypass the handlers entirely.
     */
    private fun describeStartFailure(e: Throwable): String = when (e) {
        is OutOfMemoryError -> "Not enough memory to start the scan. Try a lower quality preset."
        is UnsatisfiedLinkError -> "Native scanner library failed to load: ${e.message}"
        is NoClassDefFoundError -> "Missing dependency: ${e.message}"
        else -> e.message ?: e.javaClass.simpleName
    }

    /** Clears a fatal error so [ensureSession] is allowed to try again. */
    fun resetError() {
        if (_ui.value.phase == Phase.ERROR) {
            _ui.value = _ui.value.copy(phase = Phase.IDLE, error = null)
        }
    }

    fun onResume() = ArCoreController.onResume()

    fun onPause() = ArCoreController.onPause()

    /**
     * Called from the GL thread with the freshly updated ARCore frame.
     *
     * Everything that touches ARCore stays on this thread ([ScanController
     * .captureFrame]); the resulting plain-array snapshot is uploaded to the
     * native worker asynchronously. While a previous upload is still running
     * the frame is simply skipped — the TSDF is incremental, so dropping
     * frames only costs a little coverage, never correctness.
     */
    fun onFrame(frame: Frame) {
        val controller = scanController ?: return
        controller.updateCamera(frame)
        if (_ui.value.phase != Phase.SCANNING) return
        if (frameBusy) return
        val snapshot = controller.captureFrame(frame, captureColor = colorTick++ % 3 == 0) ?: return
        frameBusy = true
        viewModelScope.launch {
            try {
                val hud = controller.consumeSnapshot(snapshot, scanUseCase) ?: return@launch
                val report = FrameDiagnostics.report(
                    tracking = true,
                    pixelIntensity = snapshot.lightIntensity ?: 1f,
                    trackingQuality = hud.trackingQuality,
                    driftDegrees = hud.driftDegrees,
                )
                consecutiveFrameFailures = 0
                _ui.value = _ui.value.copy(
                    hud = hud,
                    hint = report.hint,
                    elapsedSeconds = hud.elapsedSeconds,
                )
            } catch (e: Throwable) {
                // A single bad frame must not tear down the scanner, but it must
                // also not be silently swallowed forever: after repeated native
                // failures the session is unusable, so stop cleanly.
                Log.w("ScanViewModel", "frame upload failed", e)
                if (++consecutiveFrameFailures >= MAX_FRAME_FAILURES) {
                    scanController?.stopScanning()
                    _ui.value = _ui.value.copy(
                        phase = Phase.ERROR,
                        error = describeStartFailure(e),
                    )
                }
            } finally {
                frameBusy = false
            }
        }
    }

    fun startScan(quality: SettingsDataStore.QualityPreset) {
        val controller = scanController ?: return
        if (_ui.value.phase == Phase.SCANNING || _ui.value.phase == Phase.FINALIZING) return

        // A session is mandatory: without it there is no pose and no depth, and
        // touching Session.update() from a null-session state used to crash the
        // process from an uncaught exception in viewModelScope.
        val session = ArCoreController.currentSession
        if (session == null) {
            _ui.value = _ui.value.copy(
                phase = Phase.ERROR,
                error = ArCoreController.lastError ?: "ARCore session is not ready",
            )
            return
        }

        viewModelScope.launch {
            try {
                val scan = scanUseCase.begin(quality)
                // ARCore exposes the camera pose on the Frame, not on the Session.
                val pose = try {
                    val frame = session.update()
                    FloatArray(16).also { frame.camera.pose.toMatrix(it, 0) }
                } catch (e: Exception) {
                    identityPose()
                }
                scanUseCase.start(pose, SystemClock.elapsedRealtimeNanos() / 1e9)
                controller.startScanning(
                    intervalMs = 2000,
                    useCase = scanUseCase,
                    onPreviewMesh = { mesh -> _ui.value = _ui.value.copy(previewMesh = mesh) },
                    onRadar = { cloud -> _ui.value = _ui.value.copy(radar = cloud) },
                )
                _ui.value = _ui.value.copy(
                    phase = Phase.SCANNING,
                    scan = scan,
                    quality = quality,
                    hint = null,
                    error = null,
                )
            } catch (e: Throwable) {
                // Throwable, not Exception: an OutOfMemoryError or an
                // UnsatisfiedLinkError is an Error, and those used to escape
                // this handler and kill the process.
                runCatching { scanUseCase.cancelAndRelease() }
                _ui.value = _ui.value.copy(
                    phase = Phase.ERROR,
                    error = describeStartFailure(e),
                )
            }
        }
    }

    fun stopAndFinalize(formatsMask: Int, targetTriangles: Int, atlasSize: Int) {
        if (_ui.value.phase != Phase.SCANNING) return
        scanController?.stopScanning()
        _ui.value = _ui.value.copy(phase = Phase.FINALIZING, finalizeFraction = 0f)
        finalizeJob = viewModelScope.launch {
            val progressJob = launch {
                while (true) {
                    val (stage, fraction) = scanUseCase.finalizeProgress()
                    _ui.value = _ui.value.copy(finalizeStage = stage, finalizeFraction = fraction)
                    delay(250)
                }
            }
            val scan = scanUseCase.finalizeAndExport(
                targetTriangles = targetTriangles,
                atlasSize = atlasSize,
                formatsMask = formatsMask,
            )
            progressJob.cancel()
            val ready = scan?.status == ScanStatus.READY
            _ui.value = _ui.value.copy(
                phase = if (ready) Phase.DONE else Phase.ERROR,
                scan = scan,
                finalizeFraction = 1f,
                error = if (ready) null else "Finalisation failed",
            )
        }
    }

    fun cancelScan() {
        scanController?.stopScanning()
        val scan = _ui.value.scan
        viewModelScope.launch {
            scanUseCase.cancelAndRelease()
            if (scan != null) repository.deleteScan(scan.id)
            _ui.value = UiState(phase = Phase.READY, showHud = _ui.value.showHud, showRadar = _ui.value.showRadar)
        }
    }

    fun shareScan(scanId: String) {
        viewModelScope.launch {
            val targets = exportUseCase.artifacts(scanId)
            if (targets.isEmpty()) return@launch
            val intent = if (targets.size == 1) {
                exportUseCase.shareIntent(targets.first().artifact)
            } else {
                exportUseCase.shareAllIntent(targets.map { it.artifact }) ?: return@launch
            }
            intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            getApplication<Application>().startActivity(intent)
        }
    }

    fun toggleHud() = _ui.value.let { _ui.value = it.copy(showHud = !it.showHud) }

    fun toggleRadar() = _ui.value.let { _ui.value = it.copy(showRadar = !it.showRadar) }

    fun setQuality(preset: SettingsDataStore.QualityPreset) {
        viewModelScope.launch { settings.setQuality(preset) }
        _ui.value = _ui.value.copy(quality = preset)
    }

    private fun identityPose() = floatArrayOf(
        1f, 0f, 0f, 0f,
        0f, 1f, 0f, 0f,
        0f, 0f, 1f, 0f,
        0f, 0f, 0f, 1f,
    )

    override fun onCleared() {
        super.onCleared()
        finalizeJob?.cancel()
        scanController?.stopScanning()
        // The session is shared, so it is released by the activity that owns the
        // AR lifetime (MainActivity.onDestroy), not by this ViewModel.
        runBlocking { runCatching { scanUseCase.cancelAndRelease() } }
    }

    private companion object {
        /** Native frame failures in a row before we give up on the session. */
        const val MAX_FRAME_FAILURES = 8
    }
}
