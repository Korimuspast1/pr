package com.google.ar.core

class Session(context: android.content.Context) {
    fun configure(config: Config) {}
    fun pause() {}
    fun resume() {}
    fun close() {}
    fun update(): Frame = Frame()
    fun setCameraTextureName(id: Int) {}
    fun isDepthModeSupported(mode: Config.DepthMode): Boolean = true
    val cameraPose: Pose get() = Pose()
}

class Config(session: Session) {
    enum class DepthMode { DISABLED, AUTOMATIC }
    enum class FocusMode { FIXED, AUTO }
    enum class LightEstimationMode { DISABLED, AMBIENT_INTENSITY, ENVIRONMENTAL_HDR }
    enum class PlaneFindingMode { DISABLED, HORIZONTAL, VERTICAL, HORIZONTAL_AND_VERTICAL }
    enum class UpdateMode { BLOCKING, LATEST_CAMERA_IMAGE }
    enum class CloudAnchorMode { DISABLED, ENABLED }

    var depthMode: DepthMode = DepthMode.DISABLED
    var focusMode: FocusMode = FocusMode.FIXED
    var lightEstimationMode: LightEstimationMode = LightEstimationMode.DISABLED
    var planeFindingMode: PlaneFindingMode = PlaneFindingMode.DISABLED
    var updateMode: UpdateMode = UpdateMode.BLOCKING
    var cloudAnchorMode: CloudAnchorMode = CloudAnchorMode.DISABLED
    var isDepthOcclusionEnabled: Boolean = false
}

class Frame {
    val camera: Camera get() = Camera()
    val timestamp: Long get() = 0L
    val lightEstimate: LightEstimate? get() = null
    fun acquireDepthImage16Bits(): android.media.Image = android.media.Image()
    fun acquireCameraImage(): android.media.Image = android.media.Image()
    fun transformCoordinates2d(
        from: Coordinates2d,
        fromCoords: java.nio.FloatBuffer,
        to: Coordinates2d,
        toCoords: java.nio.FloatBuffer,
    ) {}
}

class Camera {
    val trackingState: TrackingState get() = TrackingState.TRACKING
    val pose: Pose get() = Pose()
    val timestamp: Long get() = 0L
    val textureIntrinsics: CameraIntrinsics get() = CameraIntrinsics()
    val imageIntrinsics: CameraIntrinsics get() = CameraIntrinsics()
    fun getViewMatrix(out: FloatArray, offset: Int) {}
    fun getProjectionMatrix(out: FloatArray, offset: Int, near: Float, far: Float) {}
}

class CameraIntrinsics {
    val focalLength: FloatArray get() = FloatArray(2)
    val principalPoint: FloatArray get() = FloatArray(2)
}

class Pose {
    fun toMatrix(out: FloatArray, offset: Int) {}
    companion object { @JvmStatic fun makeTranslation(x: Float, y: Float, z: Float): Pose = Pose() }
}

class LightEstimate { val pixelIntensity: Float get() = 1f }

class Coordinates2d {
    companion object {
        @JvmStatic val TEXTURE_NORMALIZED: Coordinates2d = Coordinates2d()
        @JvmStatic val OPENGL_NORMALIZED_DEVICE_COORDINATES: Coordinates2d = Coordinates2d()
    }
}

enum class TrackingState { TRACKING, PAUSED, STOPPED }
