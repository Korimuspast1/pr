package com.scanner.app.ar

import android.graphics.Bitmap
import android.media.Image
import com.google.ar.core.Camera
import com.google.ar.core.Frame
import com.google.ar.core.TrackingState
import com.google.ar.core.exceptions.NotYetAvailableException
import com.scanner.app.domain.HudState
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs

/**
 * Converts ARCore depth / colour images into the flat buffers the native TSDF
 * consumes, and exposes intrinsics/poses in column-major float arrays.
 *
 * Module A.3: depth frames are matched to RGB by hardware timestamp; keyframes
 * are captured when [KeyframeTrigger] decides the pose moved far enough.
 */
class DepthPipeline {

    data class DepthFrame(
        val depthMetres: FloatArray,
        val width: Int,
        val height: Int,
        val intrinsics: FloatArray,
        val pose: FloatArray,
        val timestampSeconds: Double,
        val confidenceOk: Boolean,
    )

    data class ColorFrame(
        val rgba: ByteArray,
        val width: Int,
        val height: Int,
        val timestampSeconds: Double,
    )

    data class Intrinsics(
        val fx: Float,
        val fy: Float,
        val cx: Float,
        val cy: Float,
        val width: Int,
        val height: Int,
    ) {
        fun toArray() = floatArrayOf(fx, fy, cx, cy)
    }

    enum class KeyframeTrigger { NONE, TRANSLATION, ROTATION, TIME }

    private var lastKeyframePose: FloatArray? = null
    private var lastKeyframeTime = 0.0
    private var lastDepthTimestamp = 0.0
    private var smoothedPose = FloatArray(16)

    /** Reads a depth image into metres (RAW_DEPTH is uint16 millimetres). */
    fun convertDepth(image: Image, camera: Camera, timestampNs: Long): DepthFrame? {
        val width = image.width
        val height = image.height
        val plane = image.planes[0]
        val buffer = plane.buffer
        val shorts = buffer.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        val count = width * height
        if (shorts.capacity() < count) return null
        val metres = FloatArray(count)
        val rowStride = plane.rowStride / 2
        var index = 0
        for (y in 0 until height) {
            val rowStart = y * rowStride
            for (x in 0 until width) {
                val millimetres = shorts.get(rowStart + x).toInt() and 0xFFFF
                metres[index++] = if (millimetres == 0) 0f else millimetres / 1000f
            }
        }
        val intrinsics = camera.textureIntrinsics.let {
            // textureIntrinsics map to the GPU texture; use imageIntrinsics for
            // the CPU depth image instead.
            camera.imageIntrinsics
        }
        val k = Intrinsics(
            fx = intrinsics.focalLength[0],
            fy = intrinsics.focalLength[1],
            cx = intrinsics.principalPoint[0],
            cy = intrinsics.principalPoint[1],
            width = width,
            height = height,
        )
        val poseMatrix = FloatArray(16)
        camera.pose.toMatrix(poseMatrix, 0)
        lastDepthTimestamp = timestampNs / 1_000_000_000.0
        return DepthFrame(
            depthMetres = metres,
            width = width,
            height = height,
            intrinsics = k.toArray(),
            pose = poseMatrix,
            timestampSeconds = lastDepthTimestamp,
            confidenceOk = image.format == android.graphics.ImageFormat.DEPTH16,
        )
    }

    /** Reads the camera colour image as tightly packed RGBA (Bitmap copy). */
    fun convertColor(image: Image): ColorFrame? {
        val width = image.width
        val height = image.height
        val plane = image.planes[0]
        val buffer = plane.buffer
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        bitmap.copyPixelsFromBuffer(buffer)
        val bytes = ByteArray(width * height * 4)
        val pixelBuffer = ByteBuffer.allocate(width * height * 4)
        bitmap.copyPixelsToBuffer(pixelBuffer)
        pixelBuffer.get(bytes)
        bitmap.recycle()
        return ColorFrame(bytes, width, height, image.timestamp / 1_000_000_000.0)
    }

    /**
     * Decides whether to capture a keyframe after [frame]'s pose update
     * (Module A.3 rule: 15 cm translation OR 15° rotation OR 2.5 s).
     */
    fun keyframeTrigger(camera: Camera, nowSeconds: Double): KeyframeTrigger {
        if (camera.trackingState != TrackingState.TRACKING) return KeyframeTrigger.NONE
        val pose = FloatArray(16)
        camera.pose.toMatrix(pose, 0)
        val last = lastKeyframePose
        if (last == null) {
            lastKeyframePose = pose
            lastKeyframeTime = nowSeconds
            return KeyframeTrigger.TRANSLATION
        }
        val dx = pose[12] - last[12]
        val dy = pose[13] - last[13]
        val dz = pose[14] - last[14]
        val translation = kotlin.math.sqrt(dx * dx + dy * dy + dz * dz)
        val angleDegrees = rotationDegrees(last, pose)
        val elapsed = nowSeconds - lastKeyframeTime

        val trigger = when {
            translation >= 0.15f -> KeyframeTrigger.TRANSLATION
            angleDegrees >= 15.0 -> KeyframeTrigger.ROTATION
            elapsed >= 2.5 -> KeyframeTrigger.TIME
            else -> KeyframeTrigger.NONE
        }
        if (trigger != KeyframeTrigger.NONE) {
            lastKeyframePose = pose
            lastKeyframeTime = nowSeconds
        }
        return trigger
    }

    /** Angle in degrees between the rotation blocks of two column-major poses. */
    fun rotationDegrees(a: FloatArray, b: FloatArray): Double {
        // trace(Ra^T Rb) from columns: sum over i,j of a[i][j]*b[i][j]
        var trace = 0f
        for (col in 0 until 3) {
            for (row in 0 until 3) {
                trace += a[col * 4 + row] * b[col * 4 + row]
            }
        }
        val cos = ((trace - 1f) / 2f).coerceIn(-1f, 1f)
        return Math.toDegrees(kotlin.math.acos(cos).toDouble())
    }

    /**
     * Applies light exponential smoothing to the pose used for the overlay so
     * radar points do not jitter with one-frame tracking corrections.
     */
    fun smoothCameraPose(pose: FloatArray, alpha: Float = 0.35f): FloatArray {
        for (i in 0 until 16) {
            smoothedPose[i] = smoothedPose[i] * (1f - alpha) + pose[i] * alpha
        }
        // Re-orthonormalise the rotation block to keep it a valid rigid frame.
        for (col in 0 until 3) {
            var x = smoothedPose[col * 4]
            var y = smoothedPose[col * 4 + 1]
            var z = smoothedPose[col * 4 + 2]
            val len = kotlin.math.sqrt(x * x + y * y + z * z).coerceAtLeast(1e-6f)
            smoothedPose[col * 4] = x / len
            smoothedPose[col * 4 + 1] = y / len
            smoothedPose[col * 4 + 2] = z / len
        }
        smoothedPose[15] = 1f
        return smoothedPose.copyOf()
    }

    fun reset() {
        lastKeyframePose = null
        lastKeyframeTime = 0.0
        smoothedPose = FloatArray(16)
    }

    companion object {
        /** Quick tracking diagnostics for the HUD warning line. */
        fun trackingHint(frame: Frame, hud: HudState, lux: Float): String? = when {
            frame.camera.trackingState == TrackingState.PAUSED -> "Tracking lost — point at a textured area"
            lux in 0.01f..20f -> "Too dark — add light"
            hud.trackingQuality < 0.5f -> "Move slower"
            abs(hud.driftDegrees) > 15f -> "Drift detected — revisit scanned areas"
            else -> null
        }

        fun isDepthAvailable(frame: Frame): Boolean = try {
            frame.acquireDepthImage16Bits() != null
        } catch (e: NotYetAvailableException) {
            false
        }
    }
}
