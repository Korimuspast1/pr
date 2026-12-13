package com.scanner.app.security

/**
 * JNI facade over `libscanner_guard.so` (app/src/main/cpp/guard/src/guard_jni.cpp).
 *
 * Every method here is a thin pass-through; the meaningful logic (signature
 * checks, token parsing, lease MACs, device key derivation) happens in native
 * code that is not reachable from the Kotlin/Java side any other way. This
 * class is kept by proguard-rules.pro and must keep the exact name, because
 * the JNI symbol names are baked into the .so.
 */
object GuardNative {

    init {
        System.loadLibrary("scanner_guard")
    }

    /**
     * Runs the compiled-in RFC test vectors. Returns false if the native
     * library has been tampered with (patched .so, broken signature check).
     */
    external fun nativeSelfTest(): Boolean

    /** Comma-separated first 16 hex chars of each embedded trust anchor. */
    external fun nativeKeyIds(): String

    /** Derives the Ed25519 device public key (hex) from a 32-byte seed (hex). */
    external fun nativeDeriveDeviceKey(seedHex: String): String?

    /** Short, human-readable device fingerprint for support tickets. */
    external fun nativeFingerprint(publicHex: String): String?

    /** Ed25519 signature (hex) over `message`, made with the device key. */
    external fun nativeSignDevice(seedHex: String, message: String): String?

    /**
     * Verifies a `LIC1.` token against the compiled-in anchors and this
     * device's key. On success and `enableSessions`, raises the native latch
     * that `NativeScanner.createSession` requires.
     *
     * @param summaryOut receives `key=value|...` status fields (index 0)
     * @return status code; see GuardResult
     */
    external fun nativeVerifyLicense(
        token: String,
        devicePublicHex: String,
        nowSeconds: Long,
        summaryOut: Array<String?>,
        enableSessions: Boolean,
    ): Int

    /**
     * SHA-512 (hex) of the certificate that signed the running APK. Pinned on
     * first launch; a repackaged APK (Lucky Patcher) is signed with a different
     * certificate and therefore produces a different digest.
     */
    external fun nativeApkCertDigest(): String

    /**
     * Checks the signing certificate against [pinnedDigest] (empty = trust on
     * first use) and probes for debuggers/hook frameworks. [statusOut] receives
     * `cert=…|traced=…|hooked=…`.
     */
    external fun nativeRuntimeIntegrity(pinnedDigest: String, statusOut: Array<String?>): Boolean

    external fun nativeIsLicensed(): Boolean

    /** True when this build has the signing certificate pinned at compile time. */
    external fun nativeHasCompiledPin(): Boolean

    /** True when the last environment probe passed (no debugger, hooks, repack). */
    external fun nativeIntegrityOk(): Boolean

    internal external fun nativeSetLicensed(value: Boolean)

    /** Seals the offline lease with an HMAC keyed from the device seed. */
    external fun nativeSealLease(seedHex: String, payload: String): String?

    /** Opens a sealed lease; null when the MAC does not verify. */
    external fun nativeOpenLease(seedHex: String, sealed: String): String?

    // ------------------------------------------------------------------ SRP

    external fun nativeSrpExponent(identity: String, password: String, salt: ByteArray): ByteArray?

    external fun nativeSrpPublicA(xBytes: ByteArray, salt: ByteArray, random32: ByteArray): ByteArray?

    /** Returns [M1 (64 B), session key (64 B)] or an array of nulls on failure. */
    external fun nativeSrpProof(
        identity: String,
        password: String,
        salt: ByteArray,
        xBytes: ByteArray,
        aBytes: ByteArray,
        serverB: ByteArray,
    ): Array<ByteArray?>

    external fun nativeVerifyServerM2(
        clientA: ByteArray,
        clientM1: ByteArray,
        sessionKey: ByteArray,
        serverM2: ByteArray,
    ): Boolean
}
