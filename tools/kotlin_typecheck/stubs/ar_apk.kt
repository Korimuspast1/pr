package com.google.ar.core

class ArCoreApk {
    enum class Availability {
        UNKNOWN_CHECKING,
        UNKNOWN_ERROR,
        UNKNOWN_TIMED_OUT,
        UNSUPPORTED_DEVICE_NOT_CAPABLE,
        SUPPORTED_NOT_INSTALLED,
        SUPPORTED_APK_TOO_OLD,
        SUPPORTED_INSTALLED,
    }

    enum class InstallStatus { INSTALLED, INSTALL_REQUESTED }

    fun checkAvailability(context: android.content.Context): Availability = Availability.SUPPORTED_INSTALLED

    /** `userRequestedInstall` is false when ARCore is already present. */
    fun requestInstall(activity: android.app.Activity, userRequestedInstall: Boolean): InstallStatus =
        InstallStatus.INSTALLED

    companion object { @JvmStatic fun getInstance(): ArCoreApk = ArCoreApk() }
}
