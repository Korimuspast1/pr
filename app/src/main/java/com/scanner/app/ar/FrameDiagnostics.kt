package com.scanner.app.ar

import com.google.ar.core.Frame
import com.google.ar.core.TrackingState

/** Small helpers around ARCore frame state used by the scan screen. */
object FrameDiagnostics {

    data class Report(
        val tracking: Boolean,
        val depthAvailable: Boolean,
        val lightLux: Float,
        val hint: String?,
    )

    fun report(frame: Frame, trackingQuality: Float, driftDegrees: Float): Report =
        report(
            tracking = frame.camera.trackingState == TrackingState.TRACKING,
            pixelIntensity = frame.lightEstimate?.pixelIntensity ?: 0f,
            trackingQuality = trackingQuality,
            driftDegrees = driftDegrees,
        )

    /** Thread-safe variant for snapshots captured on the GL thread. */
    fun report(
        tracking: Boolean,
        pixelIntensity: Float,
        trackingQuality: Float,
        driftDegrees: Float,
    ): Report {
        val camera = tracking
        val lux = pixelIntensity * 200f  // pixelIntensity is normalised; rough lux estimate
        val hint = when {
            !camera -> "Tracking lost — point at a textured surface"
            lux < 5f -> "Too dark — add light"
            trackingQuality < 0.5f -> "Move slower"
            driftDegrees > 15f -> "Drift detected — revisit scanned areas"
            else -> null
        }
        return Report(camera, camera, lux, hint)
    }
}
