package com.scanner.app.security

/** Everything the UI needs to render the activation screen and the paywall. */
data class LicenseState(
    val checked: Boolean = false,
    val result: GuardResult = GuardResult.UNKNOWN,
    val uid: String = "",
    val sku: String = "",
    val expiresAt: Long = 0L,
    val daysRemaining: Int = -1,
    val perpetual: Boolean = false,
    val offline: Boolean = false,
    val deviceFingerprint: String = "",
    val keyIds: String = "",
    val hardwareBacked: Boolean = false,
) {
    val licensed: Boolean get() = checked && result == GuardResult.OK

    /** Days left before the app locks (perpetual licences return -1). */
    val trialEndsInDays: Int get() = daysRemaining
}
