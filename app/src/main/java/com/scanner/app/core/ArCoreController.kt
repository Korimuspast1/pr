package com.scanner.app.core

import android.app.Activity
import android.content.Context
import android.util.Log
import com.google.ar.core.ArCoreApk
import com.google.ar.core.Config
import com.google.ar.core.Session
import com.google.ar.core.exceptions.UnavailableApkTooOldException
import com.google.ar.core.exceptions.UnavailableArcoreNotInstalledException
import com.google.ar.core.exceptions.UnavailableDeviceNotCompatibleException
import com.google.ar.core.exceptions.UnavailableSdkTooOldException
import com.google.ar.core.exceptions.UnavailableUserDeclinedInstallationException
import com.scanner.app.ar.ArSessionManager
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Single process-wide owner of the ARCore [Session].
 *
 * Why this exists: previously `MainActivity`, `ScanViewModel` and the viewer
 * each constructed their own `ArSessionManager`. ARCore allows exactly **one**
 * session per process; the second `Session()` call throws and the scan screen
 * silently rendered a black viewport because its own manager had a null
 * session. Every consumer now goes through here.
 *
 * Threading: `createSession` must be called on the main thread (ARCore touches
 * the camera and the display). The session is only read from the GL thread.
 */
object ArCoreController {

    enum class Availability { UNKNOWN, READY, NEEDS_INSTALL, UNSUPPORTED_DEVICE }

    private const val TAG = "ArCoreController"

    @Volatile private var manager: ArSessionManager? = null
    @Volatile private var session: Session? = null
    @Volatile private var creating = AtomicBoolean(false)

    /** Latest known install/device state, refreshed by [refreshAvailability]. */
    @Volatile var availability: Availability = Availability.UNKNOWN
        private set

    @Volatile var lastError: String? = null
        private set

    /** True once a session exists and has been configured. */
    val isReady: Boolean get() = session != null

    val currentSession: Session? get() = session

    val capabilities: ArSessionManager.Capabilities? get() = manager?.capabilities

    /**
     * Builds (or returns) the shared session.
     *
     * @throws Exception ARCore's own exceptions are propagated so the caller can
     *   show a specific message. The session stays `null` on failure, so callers
     *   must never assume [isReady] afterwards.
     */
    @Synchronized
    fun createSession(activity: Activity, onImuSample: (FloatArray, FloatArray, Long) -> Unit): Session {
        session?.let { return it }
        check(creating.compareAndSet(false, true)) { "ARCore session creation already in progress" }
        try {
            val mgr = manager ?: ArSessionManager(activity.applicationContext, onImuSample).also {
                manager = it
            }
            val created = mgr.createSession(activity)
            session = created
            availability = Availability.READY
            lastError = null
            Log.i(TAG, "session ready")
            return created
        } catch (e: Exception) {
            lastError = ArSessionManager.describeError(e)
            Log.e(TAG, "session creation failed: ${e.javaClass.simpleName} ${e.message}")
            throw e
        } finally {
            creating.set(false)
        }
    }

    /** Asks ARCore to install/update itself if needed. Must run on the main thread. */
    fun requestInstall(activity: Activity): Boolean =
        try {
            ArCoreApk.getInstance().requestInstall(activity, session == null) ==
                ArCoreApk.InstallStatus.INSTALLED
        } catch (e: Exception) {
            lastError = ArSessionManager.describeError(e)
            false
        }

    fun refreshAvailability(activity: Activity) {
        availability = try {
            when (ArCoreApk.getInstance().checkAvailability(activity)) {
                ArCoreApk.Availability.SUPPORTED_INSTALLED -> Availability.READY
                ArCoreApk.Availability.SUPPORTED_APK_TOO_OLD,
                ArCoreApk.Availability.SUPPORTED_NOT_INSTALLED -> Availability.NEEDS_INSTALL
                ArCoreApk.Availability.UNSUPPORTED_DEVICE_NOT_CAPABLE -> Availability.UNSUPPORTED_DEVICE
                else -> Availability.UNKNOWN
            }
        } catch (e: Exception) {
            Availability.UNKNOWN
        }
    }

    fun onResume() = manager?.onResume()

    fun onPause() = manager?.onPause()

    /** Releases the session. Safe to call more than once. */
    @Synchronized
    fun release() {
        try {
            manager?.onDestroy()
        } catch (e: Exception) {
            Log.w(TAG, "error releasing session", e)
        }
        manager = null
        session = null
        availability = Availability.UNKNOWN
    }

    /** Maps ARCore failures to text the UI can show. */
    fun describe(e: Throwable): String = when (e) {
        is UnavailableArcoreNotInstalledException -> "ARCore is not installed on this device"
        is UnavailableUserDeclinedInstallationException -> "ARCore installation was declined"
        is UnavailableApkTooOldException -> "ARCore needs an update"
        is UnavailableSdkTooOldException -> "This app is too old for the installed ARCore"
        is UnavailableDeviceNotCompatibleException -> "This device is not ARCore compatible"
        is IllegalStateException -> e.message ?: "ARCore session is not ready"
        else -> e.message ?: "ARCore failed to start"
    }

    /** Test/debug helper: forget the cached support check. */
    fun resetForTesting() {
        release()
        availability = Availability.UNKNOWN
        lastError = null
    }
}
