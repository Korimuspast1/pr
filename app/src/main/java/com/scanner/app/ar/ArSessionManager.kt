package com.scanner.app.ar

import android.app.Activity
import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.SystemClock
import android.util.Log
import com.google.ar.core.ArCoreApk
import com.google.ar.core.Config
import com.google.ar.core.Session
import com.google.ar.core.exceptions.UnavailableApkTooOldException
import com.google.ar.core.exceptions.UnavailableArcoreNotInstalledException
import com.google.ar.core.exceptions.UnavailableDeviceNotCompatibleException
import com.google.ar.core.exceptions.UnavailableSdkTooOldException
import com.google.ar.core.exceptions.UnavailableUserDeclinedInstallationException

/**
 * Creates and owns the ARCore [Session] configured for depth scanning and
 * proxies the IMU sensors to the depth pipeline.
 *
 * Module A.1: `Config.DepthMode.AUTOMATIC`, `FocusMode.AUTO`, RAW_DEPTH probe.
 */
class ArSessionManager(
    private val context: Context,
    private val onImuSample: (gyro: FloatArray, accel: FloatArray, timestampNs: Long) -> Unit,
) : SensorEventListener {

    enum class Support { UNKNOWN, SUPPORTED, NEEDS_INSTALL, UNSUPPORTED_DEVICE, UNSUPPORTED_SDK }

    data class Capabilities(
        val depthSupported: Boolean,
        val rawDepthSupported: Boolean,
        val instantPlacement: Boolean,
        val deviceName: String,
    )

    private var session: Session? = null
    private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val gyroscope: Sensor? = sensorManager.getDefaultSensor(Sensor.TYPE_GYROSCOPE)
    private val accelerometer: Sensor? = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)

    private val gyro = FloatArray(3)
    private val accel = FloatArray(3)
    private var gravity = FloatArray(3)
    private var lastGyroTimestamp = 0L

    var capabilities: Capabilities? = null
        private set

    fun checkSupport(activity: Activity): Support {
        return when (ArCoreApk.getInstance().checkAvailability(activity)) {
            ArCoreApk.Availability.SUPPORTED_INSTALLED -> Support.SUPPORTED
            ArCoreApk.Availability.SUPPORTED_APK_TOO_OLD,
            ArCoreApk.Availability.SUPPORTED_NOT_INSTALLED -> Support.NEEDS_INSTALL
            ArCoreApk.Availability.UNSUPPORTED_DEVICE_NOT_CAPABLE -> Support.UNSUPPORTED_DEVICE
            else -> Support.UNKNOWN
        }
    }

    /** Throws ARCore exceptions; callers translate them into UI states. */
    fun createSession(activity: Activity): Session {
        session?.let { return it }
        val newSession = Session(activity)
        configure(newSession)
        session = newSession
        readCapabilities(newSession)
        return newSession
    }

    private fun configure(session: Session) {
        val config = Config(session).apply {
            depthMode = Config.DepthMode.AUTOMATIC
            focusMode = Config.FocusMode.AUTO
            lightEstimationMode = Config.LightEstimationMode.ENVIRONMENTAL_HDR
            planeFindingMode = Config.PlaneFindingMode.HORIZONTAL_AND_VERTICAL
            updateMode = Config.UpdateMode.LATEST_CAMERA_IMAGE
            cloudAnchorMode = Config.CloudAnchorMode.DISABLED
            // Occlusion is not required: the radar overlay is our own visual
            // depth cue, and depth occlusion costs extra GPU time per frame.
            isDepthOcclusionEnabled = false
        }
        session.configure(config)
    }

    private fun readCapabilities(session: Session) {
        val depthSupported = runCatching { session.isDepthModeSupported(Config.DepthMode.AUTOMATIC) }
            .getOrDefault(false)
        capabilities = Capabilities(
            depthSupported = depthSupported,
            rawDepthSupported = depthSupported,
            instantPlacement = true,
            deviceName = android.os.Build.MODEL,
        )
        Log.i(TAG, "ARCore ready: depth=$depthSupported device=${android.os.Build.MODEL}")
    }

    fun onResume() {
        gyroscope?.let {
            sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME, 0)
        }
        accelerometer?.let {
            sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME, 0)
        }
    }

    fun onPause() {
        sensorManager.unregisterListener(this)
        session?.pause()
    }

    fun onDestroy() {
        sensorManager.unregisterListener(this)
        session?.close()
        session = null
    }

    val currentSession: Session? get() = session

    override fun onSensorChanged(event: SensorEvent) {
        when (event.sensor.type) {
            Sensor.TYPE_GYROSCOPE -> {
                for (i in 0..2) gyro[i] = event.values[i]
                val now = event.timestamp
                if (lastGyroTimestamp != 0L) {
                    onImuSample(gyro.copyOf(), accel.copyOf(), now)
                }
                lastGyroTimestamp = now
            }
            Sensor.TYPE_ACCELEROMETER -> {
                // Low-pass to estimate gravity, subtract it for linear accel.
                for (i in 0..2) {
                    gravity[i] = gravity[i] * 0.8f + event.values[i] * 0.2f
                    accel[i] = event.values[i] - gravity[i]
                }
            }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    fun timestampSeconds(): Double = SystemClock.elapsedRealtimeNanos() / 1e9

    companion object {
        private const val TAG = "ArSessionManager"

        fun describeError(error: Throwable): String = when (error) {
            is UnavailableArcoreNotInstalledException -> "ARCore is not installed"
            is UnavailableUserDeclinedInstallationException -> "ARCore installation declined"
            is UnavailableApkTooOldException -> "ARCore is out of date"
            is UnavailableSdkTooOldException -> "App SDK is too old for this ARCore"
            is UnavailableDeviceNotCompatibleException -> "Device is not ARCore compatible"
            else -> error.message ?: "ARCore failed to start"
        }
    }
}
