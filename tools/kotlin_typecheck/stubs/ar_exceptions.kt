package com.google.ar.core.exceptions

open class ArCoreException : Exception()
class NotYetAvailableException : ArCoreException()
class UnavailableArcoreNotInstalledException : ArCoreException()
class UnavailableUserDeclinedInstallationException : ArCoreException()
class UnavailableApkTooOldException : ArCoreException()
class UnavailableSdkTooOldException : ArCoreException()
class UnavailableDeviceNotCompatibleException : ArCoreException()
