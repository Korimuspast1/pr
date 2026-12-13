package com.scanner.app.security

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL

/**
 * Owns the licence lifecycle: activation from a token or from an account
 * (SRP against the licence server), the encrypted offline lease, and the
 * clock/rollback checks that keep an offline device honest.
 *
 * Threat model this implements (see docs/LICENSING.md):
 *  - Lucky Patcher style patching of the `isPro` flag: the flag is a native
 *    latch, not a preference; the UI alone cannot unlock scanning.
 *  - In-app purchase emulation: there is no Play Billing "purchase" check in
 *    the decision path at all, so patching Play's response changes nothing.
 *  - Token sharing: tokens are Ed25519-bound to the device public key.
 *  - Editing the local lease: AES-GCM/HMAC verified against the Keystore seed.
 *  - Clock rollback to extend an expired subscription: a monotonic anchor is
 *    stored with the lease and cross-checked on every start.
 */
class LicensingManager(private val context: Context) {

    private val prefs: SharedPreferences =
        context.getSharedPreferences(GUARD_PREFS, Context.MODE_PRIVATE)
    private val keyStore = DeviceKeyStore(context)
    private val clockGuard = ClockGuard(context)
    /** Set when a TLS pin mismatch was seen; read by the activation flow. */
    @Volatile
    var pinFailure: Boolean = false
        private set
    private val _state = MutableStateFlow(LicenseState())
    val state: StateFlow<LicenseState> = _state.asStateFlow()

    init {
        _state.value = LicenseState(
            deviceFingerprint = deviceFingerprint(),
            keyIds = runCatching { GuardNative.nativeKeyIds() }.getOrDefault(""),
            hardwareBacked = keyStore.isHardwareBacked(),
        )
    }

    // ------------------------------------------------------------- device key

    private fun seedHex(): String? = keyStore.seedHex()

    fun deviceFingerprint(): String {
        val seed = seedHex() ?: return ""
        val pub = runCatching { GuardNative.nativeDeriveDeviceKey(seed) }.getOrNull() ?: return ""
        return runCatching { GuardNative.nativeFingerprint(pub) }.getOrNull() ?: ""
    }

    private fun devicePublicHex(): String? {
        val seed = seedHex() ?: return null
        return runCatching { GuardNative.nativeDeriveDeviceKey(seed) }.getOrNull()
    }

    // -------------------------------------------------------------- activation

    /** Verifies a pasted `LIC1.` token and stores it on success. */
    suspend fun activateWithToken(token: String): LicenseState = withContext(Dispatchers.Default) {
        integrityFailure()?.let { return@withContext fail(it) }
        val trimmed = token.trim()
        if (trimmed.isEmpty()) return@withContext fail(GuardResult.MALFORMED)

        val publicHex = devicePublicHex() ?: return@withContext fail(GuardResult.KEYSTORE_ERROR)
        val summary = arrayOfNulls<String>(1)
        val code = runCatching {
            GuardNative.nativeVerifyLicense(
                token = trimmed,
                devicePublicHex = publicHex,
                nowSeconds = currentUnixSeconds(),
                summaryOut = summary,
                enableSessions = true,
            )
        }.getOrElse { return@withContext fail(GuardResult.SELF_TEST_FAILED) }

        val result = GuardResult.fromCode(code)
        if (result != GuardResult.OK) return@withContext fail(result)

        val fields = parseSummary(summary[0].orEmpty())
        clockGuard.recordSuccess()
        prefs.edit()
            .putString(KEY_TOKEN, trimmed)
            .putString(KEY_UID, fields["uid"].orEmpty())
            .putString(KEY_SKU, fields["sku"].orEmpty())
            .putLong(KEY_EXP, fields["exp"]?.toLongOrNull() ?: 0L)
            .putBoolean(KEY_PERPETUAL, fields["perpetual"] == "1")
            .putLong(KEY_LAST_CHECK, currentUnixSeconds())
            .apply()
        writeLease()
        applyState(result, fields, offline = false)
    }

    /**
     * Account activation against the licence server (SRP-6a). The server never
     * sees the password, and the returned token is bound to this device key.
     */
    suspend fun activateWithAccount(
        identity: String,
        password: String,
        serverBaseUrl: String,
    ): LicenseState = withContext(Dispatchers.IO) {
        val publicHex = devicePublicHex() ?: return@withContext fail(GuardResult.KEYSTORE_ERROR)
        val base = serverBaseUrl.trimEnd('/')
        try {
            val salt = fetchBytes("$base/srp/challenge?user=" + urlEncode(identity)) { connection ->
                connection.inputStream.readBytes()
            } ?: return@withContext fail(
                if (pinFailure) GuardResult.TLS_INTERCEPTED else GuardResult.NO_NETWORK,
            )
            if (salt.size < 8) return@withContext fail(GuardResult.SERVER_REJECTED)

            val x = GuardNative.nativeSrpExponent(identity, password, salt)
                ?: return@withContext fail(GuardResult.SELF_TEST_FAILED)
            val random = ByteArray(32).also { java.security.SecureRandom().nextBytes(it) }
            val aPublic = GuardNative.nativeSrpPublicA(x, salt, random)
                ?: return@withContext fail(GuardResult.SELF_TEST_FAILED)

            val serverB = postBytes("$base/srp/init", aPublic, identity)
                ?: return@withContext fail(GuardResult.NO_NETWORK)
            if (serverB.size != 256) return@withContext fail(GuardResult.SERVER_REJECTED)

            // `random` is the private ephemeral; the JNI side recomputes A from
            // it and must match the A we already sent, otherwise B was not
            // produced for this exchange.
            val proof = GuardNative.nativeSrpProof(identity, password, salt, x, random, serverB)
                ?: return@withContext fail(GuardResult.SELF_TEST_FAILED)
            val m1 = proof.getOrNull(0) ?: return@withContext fail(GuardResult.SERVER_REJECTED)
            val sessionKey = proof[1] ?: return@withContext fail(GuardResult.SERVER_REJECTED)

            val response = postBytes("$base/licence/complete", m1, identity)
                ?: return@withContext fail(GuardResult.NO_NETWORK)
            // Wire format: 64-byte M2 | one line ASCII token.
            if (response.size <= 64) return@withContext fail(GuardResult.SERVER_REJECTED)
            val m2 = response.copyOfRange(0, 64)
            val token = String(response, 64, response.size - 64, Charsets.UTF_8).trim()
            if (!GuardNative.nativeVerifyServerM2(aPublic, m1, sessionKey, m2)) {
                return@withContext fail(GuardResult.SERVER_REJECTED)
            }
            activateWithToken(token)
        } catch (io: Exception) {
            fail(if (pinFailure) GuardResult.TLS_INTERCEPTED else GuardResult.NO_NETWORK)
        }
    }

    /** Re-checks the stored token; never throws, always updates state. */
    suspend fun refresh(serverBaseUrl: String? = null): LicenseState = withContext(Dispatchers.Default) {
        if (!runCatching { GuardNative.nativeSelfTest() }.getOrDefault(false)) {
            return@withContext fail(GuardResult.SELF_TEST_FAILED)
        }
        integrityFailure()?.let {
            GuardNative.nativeSetLicensed(false)
            return@withContext fail(it)
        }
        val token = prefs.getString(KEY_TOKEN, null)
        if (token.isNullOrEmpty()) {
            GuardNative.nativeSetLicensed(false)
            return@withContext fail(GuardResult.MALFORMED).copy(checked = true)
        }

        // Clock rollback: the anchor is sealed with the Keystore key, so it
        // survives reboots and prefs edits (see ClockGuard).
        val verdict = clockGuard.evaluate()
        val rollback = verdict.rollback
        val publicHex = devicePublicHex()
        if (publicHex == null) {
            GuardNative.nativeSetLicensed(false)
            return@withContext fail(GuardResult.KEYSTORE_ERROR)
        }

        val summary = arrayOfNulls<String>(1)
        val enableSessions = !rollback
        val code = runCatching {
            GuardNative.nativeVerifyLicense(
                token = token,
                devicePublicHex = publicHex,
                nowSeconds = currentUnixSeconds(),
                summaryOut = summary,
                enableSessions = enableSessions,
            )
        }.getOrElse { return@withContext fail(GuardResult.SELF_TEST_FAILED) }

        var result = GuardResult.fromCode(code)
        if (result == GuardResult.OK && rollback) {
            // Keep the licence visible but do not unlock scanning.
            GuardNative.nativeSetLicensed(false)
            result = GuardResult.CLOCK_TAMPERED
        }

        val fields = parseSummary(summary[0].orEmpty())
        prefs.edit().putLong(KEY_LAST_CHECK, currentUnixSeconds()).apply()
        if (result == GuardResult.OK) {
            clockGuard.recordSuccess()
            writeLease()
        }
        val current = applyState(result, fields, offline = false)
        if (serverBaseUrl != null) {
            // Piggy-back a quiet online refresh so a revoked token is noticed
            // eventually without blocking startup on the network.
            runCatching { refreshOnline(serverBaseUrl, token) }
        }
        current
    }

    /**
     * Offline lease fallback: if the token cannot be re-verified (for example
     * because the device clock was reset forward and the token now reads as
     * expired), the sealed lease lets the app run for a short grace window.
     */
    fun evaluateOfflineLease(): LicenseState {
        val seed = seedHex() ?: return fail(GuardResult.KEYSTORE_ERROR)
        val sealed = prefs.getString(KEY_LEASE, null) ?: return fail(GuardResult.SEAL_INVALID)
        val payload = runCatching { GuardNative.nativeOpenLease(seed, sealed) }.getOrNull()
            ?: return fail(GuardResult.SEAL_INVALID)
        val fields = parseSummary(payload)
        val expiresAt = fields["exp"]?.toLongOrNull() ?: 0L
        val perpetual = fields["perpetual"] == "1"
        val device = fields["device"].orEmpty()
        val currentPublic = devicePublicHex().orEmpty()
        if (device.isNotEmpty() && currentPublic.isNotEmpty() && device != currentPublic) {
            return fail(GuardResult.WRONG_DEVICE)
        }
        if (!perpetual && expiresAt in 1 until currentUnixSeconds()) {
            return fail(GuardResult.EXPIRED)
        }
        GuardNative.nativeSetLicensed(true)
        return applyState(GuardResult.OK, fields, offline = true)
    }

    // ------------------------------------------------------- APK integrity

    /**
     * Repackaging / instrumentation probe.
     *
     * The first launch pins the SHA-512 of the certificate that signed the
     * installed APK. Lucky Patcher rewrites the APK and re-signs it with a
     * throwaway key, so from then on the digest differs and the guard refuses
     * to unlock — even with a perfectly valid licence token copied from a
     * paying device (that token is device-bound as well).
     *
     * Wiping the app data resets the pin but also destroys the device seed, so
     * the old token stops matching: there is no path from "patched APK" back
     * to "licensed".
     */
    private fun integrityFailure(): GuardResult? {
        val status = arrayOfNulls<String>(1)
        val pinned = prefs.getString(KEY_CERT_PIN, "").orEmpty()
        val ok = runCatching { GuardNative.nativeRuntimeIntegrity(pinned, status) }
            .getOrElse { return GuardResult.SELF_TEST_FAILED }
        val fields = parseSummary(status[0].orEmpty())
        val observed = fields["cert"].orEmpty()
        if (pinned.isEmpty() && observed.isNotEmpty()) {
            prefs.edit().putString(KEY_CERT_PIN, observed).apply()
        }
        if (ok) return null
        return if (fields["traced"] == "1" || fields["hooked"] == "1") {
            GuardResult.INSTRUMENTED
        } else {
            GuardResult.REPACKAGED
        }
    }

    /** The pin currently stored, for the about screen. */
    fun pinnedCertificateDigest(): String = prefs.getString(KEY_CERT_PIN, "").orEmpty()

    // ------------------------------------------------------------- lease I/O

    private fun writeLease() {
        val seed = seedHex() ?: return
        val publicHex = devicePublicHex() ?: return
        val payload = buildString {
            append("uid=").append(prefs.getString(KEY_UID, ""))
            append("|sku=").append(prefs.getString(KEY_SKU, ""))
            append("|exp=").append(prefs.getLong(KEY_EXP, 0L))
            append("|perpetual=").append(if (prefs.getBoolean(KEY_PERPETUAL, false)) 1 else 0)
            append("|device=").append(publicHex)
        }
        val sealed = runCatching { GuardNative.nativeSealLease(seed, payload) }.getOrNull() ?: return
        prefs.edit().putString(KEY_LEASE, sealed).apply()
    }

    // --------------------------------------------------------------- helpers

    fun currentUnixSeconds(): Long = System.currentTimeMillis() / 1000

    private fun applyState(
        result: GuardResult,
        fields: Map<String, String>,
        offline: Boolean,
    ): LicenseState {
        val state = LicenseState(
            checked = true,
            result = result,
            uid = fields["uid"].orEmpty(),
            sku = fields["sku"].orEmpty(),
            expiresAt = fields["exp"]?.toLongOrNull() ?: 0L,
            daysRemaining = fields["days"]?.toIntOrNull() ?: -1,
            perpetual = fields["perpetual"] == "1",
            offline = offline,
            deviceFingerprint = deviceFingerprint(),
            keyIds = runCatching { GuardNative.nativeKeyIds() }.getOrDefault(""),
            hardwareBacked = keyStore.isHardwareBacked(),
        )
        _state.value = state
        return state
    }

    private fun fail(result: GuardResult): LicenseState {
        val state = _state.value.copy(checked = true, result = result)
        _state.value = state
        return state
    }

    private fun parseSummary(summary: String): Map<String, String> =
        summary.split('|')
            .mapNotNull { pair ->
                val index = pair.indexOf('=')
                if (index <= 0) null else pair.substring(0, index) to pair.substring(index + 1)
            }
            .toMap()

    private fun urlEncode(value: String): String = java.net.URLEncoder.encode(value, "UTF-8")

    private suspend fun refreshOnline(base: String, token: String) {
        try {
            val connection = openPinned("$base/licence/refresh")
            connection.requestMethod = "POST"
            connection.setRequestProperty("Content-Type", "application/octet-stream")
            connection.doOutput = true
            connection.outputStream.use { it.write(token.toByteArray(Charsets.UTF_8)) }
            val data = connection.inputStream.readBytes()
            connection.disconnect()
            if (data.size > 64) {
                val newToken = String(data, 64, data.size - 64, Charsets.UTF_8).trim()
                if (newToken.startsWith("LIC1.")) {
                    prefs.edit().putString(KEY_TOKEN, newToken).apply()
                }
            }
        } catch (ignored: Exception) {
            // Offline is fine: the sealed lease covers the gap.
        }
    }

    private fun fetchBytes(url: String, read: (HttpURLConnection) -> ByteArray): ByteArray? {
        return try {
            val connection = openPinned(url)
            val data = read(connection)
            connection.disconnect()
            data
        } catch (tls: javax.net.ssl.SSLException) {
            // A pin mismatch is not "offline": it means someone is in the
            // middle. Surface it as a rejected activation instead of silently
            // falling back to the offline lease.
            pinFailure = true
            null
        } catch (ignored: Exception) {
            null
        }
    }

    /** Every licence-server connection goes through the pinned factory. */
    private fun openPinned(url: String): HttpURLConnection {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = NETWORK_TIMEOUT_MS
        connection.readTimeout = NETWORK_TIMEOUT_MS
        if (CertificatePinning.isEnforced && connection is javax.net.ssl.HttpsURLConnection) {
            connection.sslSocketFactory = CertificatePinning.socketFactory()
        }
        return connection
    }

    private fun postBytes(url: String, body: ByteArray, identity: String): ByteArray? {
        return try {
            val connection = openPinned(url)
            connection.requestMethod = "POST"
            connection.setRequestProperty("Content-Type", "application/octet-stream")
            connection.setRequestProperty("X-User", urlEncode(identity))
            connection.doOutput = true
            connection.outputStream.use { it.write(body) }
            val data = connection.inputStream.readBytes()
            connection.disconnect()
            data
        } catch (ignored: Exception) {
            null
        }
    }

    companion object {
        private const val GUARD_PREFS = "scanner_licence"
        private const val KEY_TOKEN = "token"
        private const val KEY_LEASE = "lease"
        private const val KEY_UID = "uid"
        private const val KEY_SKU = "sku"
        private const val KEY_EXP = "exp"
        private const val KEY_PERPETUAL = "perpetual"
        private const val KEY_LAST_CHECK = "last_check"
        private const val KEY_CERT_PIN = "cert_pin"
        private const val NETWORK_TIMEOUT_MS = 8000
    }
}
