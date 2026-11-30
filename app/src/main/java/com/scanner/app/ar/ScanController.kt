package com.scanner.app.ar

import android.util.Log
import com.google.ar.core.Frame
import com.google.ar.core.TrackingState
import com.google.ar.core.exceptions.NotYetAvailableException
import com.scanner.app.domain.HudState
import com.scanner.app.domain.MeshGeometry
import com.scanner.app.domain.RadarCloud
import com.scanner.app.domain.ScanEnvironmentUseCase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Glue between ARCore frames and the native reconstruction session.
 *
 * One instance per scan screen. `processFrame` is called from the GL thread on
 * every ARCore update; depth/keyframe transfer is executed on the single
 * native worker of [ScanEnvironmentUseCase] so the render loop never blocks.
 */
class ScanController(
    private val scope: CoroutineScope,
    private val onFrameReady: () -> Unit,
) {
    private val pipeline = DepthPipeline()
    private val _tracking = MutableStateFlow(ScanTrackingState.SEARCHING)
    val tracking: StateFlow<ScanTrackingState> = _tracking.asStateFlow()

    private val _frame = MutableStateFlow(ArFrameSnapshot())
    val frame: StateFlow<ArFrameSnapshot> = _frame.asStateFlow()

    private var previewJob: Job? = null
    private var lastDepthTimestamp = 0.0
    private var lastColorTimestamp = 0.0
    var isScanning: Boolean = false
        private set

    data class ArFrameSnapshot(
        val viewMatrix: FloatArray = identity(),
        val projectionMatrix: FloatArray = identity(),
        val pose: FloatArray = identity(),
        val timestampSeconds: Double = 0.0,
        val valid: Boolean = false,
    ) {
        companion object {
            private fun identity() = floatArrayOf(
                1f, 0f, 0f, 0f,
                0f, 1f, 0f, 0f,
                0f, 0f, 1f, 0f,
                0f, 0f, 0f, 1f,
            )
        }
    }

    enum class ScanTrackingState { SEARCHING, TRACKING, PAUSED }

    /** Updates the live camera snapshot; call from the GL thread. */
    fun updateCamera(frame: Frame): ArFrameSnapshot {
        val camera = frame.camera
        _tracking.value = when (camera.trackingState) {
            TrackingState.TRACKING -> ScanTrackingState.TRACKING
            TrackingState.PAUSED -> ScanTrackingState.PAUSED
            else -> ScanTrackingState.SEARCHING
        }
        if (camera.trackingState != TrackingState.TRACKING) {
            _frame.value = _frame.value.copy(valid = false)
            return _frame.value
        }
        val view = FloatArray(16)
        val projection = FloatArray(16)
        camera.getViewMatrix(view, 0)
        camera.getProjectionMatrix(projection, 0, 0.05f, 20f)
        val pose = FloatArray(16)
        camera.pose.toMatrix(pose, 0)
        val snapshot = ArFrameSnapshot(
            viewMatrix = pipeline.smoothCameraPose(view),
            projectionMatrix = projection,
            pose = pose,
            timestampSeconds = frame.timestamp / 1_000_000_000.0,
            valid = true,
        )
        _frame.value = snapshot
        return snapshot
    }

    /**
     * GL-thread part of the frame pipeline.
     *
     * ARCore objects may only be touched on the thread that called
     * `session.update()` (the GL thread). This captures everything the native
     * session needs into plain arrays; [consumeSnapshot] pushes them to the
     * reconstruction worker. `session.update()` itself is called by
     * [ArSceneRenderer] before this runs, so the frame is always fresh.
     */
    fun captureFrame(frame: Frame, captureColor: Boolean): FrameSnapshot? {
        if (!isScanning) return null
        val camera = frame.camera
        if (camera.trackingState != TrackingState.TRACKING) return null

        val depthImage = try {
            frame.acquireDepthImage16Bits()
        } catch (e: NotYetAvailableException) {
            return null
        }
        val depthFrame = depthImage.use { pipeline.convertDepth(it, camera, frame.timestamp) } ?: return null
        if (depthFrame.timestampSeconds == lastDepthTimestamp) return null
        lastDepthTimestamp = depthFrame.timestampSeconds

        val color = if (captureColor) tryColorFrame(frame) else null
        val lightIntensity = runCatching { frame.lightEstimate?.pixelIntensity }.getOrNull()

        val trigger = pipeline.keyframeTrigger(camera, depthFrame.timestampSeconds)
        var keyframe: DepthPipeline.ColorFrame? = null
        var keyframeIntrinsics: FloatArray? = null
        if (trigger != DepthPipeline.KeyframeTrigger.NONE) {
            keyframe = color ?: tryColorFrame(frame)
            if (keyframe != null) {
                val intrinsics = camera.textureIntrinsics
                keyframeIntrinsics = floatArrayOf(
                    intrinsics.focalLength[0],
                    intrinsics.focalLength[1],
                    intrinsics.principalPoint[0],
                    intrinsics.principalPoint[1],
                )
            }
        }
        return FrameSnapshot(depthFrame, color, keyframe, keyframeIntrinsics, trigger, lightIntensity)
    }

    data class FrameSnapshot(
        val depth: DepthPipeline.DepthFrame,
        val color: DepthPipeline.ColorFrame?,
        val keyframe: DepthPipeline.ColorFrame?,
        val keyframeIntrinsics: FloatArray?,
        val trigger: DepthPipeline.KeyframeTrigger,
        val lightIntensity: Float?,
    )

    /** Worker-thread part: uploads the snapshot to the native TSDF session. */
    suspend fun consumeSnapshot(snapshot: FrameSnapshot, useCase: ScanEnvironmentUseCase): HudState? {
        val depth = snapshot.depth
        val ok = useCase.pushDepth(
            depthMetres = depth.depthMetres,
            width = depth.width,
            height = depth.height,
            intrinsics = depth.intrinsics,
            pose = depth.pose,
            timestampSeconds = depth.timestampSeconds,
            rgba = snapshot.color?.rgba,
            colorWidth = snapshot.color?.width ?: 0,
            colorHeight = snapshot.color?.height ?: 0,
        )
        if (!ok) return null
        val keyframe = snapshot.keyframe
        val intrinsics = snapshot.keyframeIntrinsics
        if (keyframe != null && intrinsics != null) {
            useCase.pushKeyframe(
                rgba = keyframe.rgba,
                width = keyframe.width,
                height = keyframe.height,
                intrinsics = intrinsics,
                pose = depth.pose,
                timestampSeconds = depth.timestampSeconds,
            )
            Log.d(TAG, "keyframe captured (${snapshot.trigger.name}) ${keyframe.width}x${keyframe.height}")
        }
        return useCase.hud.value
    }

    private fun tryColorFrame(frame: Frame): DepthPipeline.ColorFrame? {
        val timestamp = frame.timestamp / 1_000_000_000.0
        if (timestamp == lastColorTimestamp) return null
        return try {
            frame.acquireCameraImage().use { image ->
                pipeline.convertColor(image)?.also { lastColorTimestamp = timestamp }
            }
        } catch (e: NotYetAvailableException) {
            null
        } catch (e: Exception) {
            Log.w(TAG, "colour frame unavailable", e)
            null
        }
    }

    /** Starts the 2 s preview-mesh + radar extraction loop (Module A.2 / B.1). */
    fun startScanning(
        intervalMs: Long,
        useCase: ScanEnvironmentUseCase,
        onPreviewMesh: (MeshGeometry) -> Unit,
        onRadar: (RadarCloud) -> Unit,
    ) {
        isScanning = true
        previewJob?.cancel()
        previewJob = scope.launch(Dispatchers.Default) {
            var tick = 0L
            while (isActive) {
                delay(intervalMs)
                // Stride 2 every tick: a full-resolution surface-nets extraction
                // twice a second was the single largest CPU/GC source on device.
                val mesh = useCase.previewMesh(voxelStride = 2f)
                val radar = useCase.radarCloud(maxPoints = 8_000)
                withContext(Dispatchers.Main) {
                    onPreviewMesh(mesh)
                    onRadar(radar)
                    onFrameReady()
                }
                tick++
            }
        }
    }

    fun stopScanning() {
        isScanning = false
        previewJob?.cancel()
        previewJob = null
        pipeline.reset()
    }

    fun reset() {
        pipeline.reset()
        lastDepthTimestamp = 0.0
        lastColorTimestamp = 0.0
    }

    companion object {
        private const val TAG = "ScanController"
    }
}
