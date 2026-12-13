package com.scanner.app.security

/** Status codes shared with native code; must match msgate::Code in engine.h. */
enum class GuardResult(val code: Int, val userMessage: String) {
    OK(0, "Licence active"),
    MALFORMED(1, "This licence key is not readable. Check for missing characters."),
    BAD_SIGNATURE(2, "This licence key is not genuine."),
    WRONG_DEVICE(3, "This licence belongs to a different device."),
    EXPIRED(4, "This licence has expired."),
    NOT_YET_VALID(5, "The device clock is wrong. Set the correct date and try again."),
    UNKNOWN_KEY(6, "This licence was issued for another store or product."),
    UNSUPPORTED(7, "This app version does not support that licence format."),
    CLOCK_TAMPERED(8, "The device clock moved backwards. Connect to the internet to resync."),
    SEAL_INVALID(9, "Local licence data was modified and has been reset."),
    SELF_TEST_FAILED(10, "Integrity check failed. Reinstall the app from the store."),
    KEYSTORE_ERROR(11, "Could not access secure storage on this device."),
    NO_NETWORK(12, "No connection to the licence server."),
    SERVER_REJECTED(13, "The licence server rejected this activation."),
    REPACKAGED(14, "This APK was modified or re-signed. Install MonoScan from the store."),
    INSTRUMENTED(15, "A hooking/debugging framework was detected. Close it and retry."),
    TLS_INTERCEPTED(16, "The connection to the licence server is being intercepted."),
    UNKNOWN(99, "Unknown licence error."),
    ;

    companion object {
        fun fromCode(code: Int): GuardResult = entries.firstOrNull { it.code == code } ?: UNKNOWN
    }
}
