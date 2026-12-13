package com.scanner.app.security

import android.content.Context
import android.os.SystemClock

/**
 * Defence against "set the clock back" licence extension.
 *
 * Three independent anchors are kept, and the guard trusts the *latest* of
 * them:
 *
 *  1. wall clock of the last successful check, sealed with the Android
 *     Keystore key (survives reboots and data-dir edits, dies with an uninstall),
 *  2. `SystemClock.elapsedRealtime()` of the last check, which cannot be moved
 *     backwards without a reboot,
 *  3. a monotonically increasing check counter, also sealed.
 *
 * A reboot resets (2) but not (1); `pm clear` resets all three, which also
 * destroys the device seed — so the old licence token stops matching, and the
 * attacker has gained nothing.
 */
class ClockGuard(context: Context) {

    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val keyStore = DeviceKeyStore(context)

    /** Result of a rollback probe. */
    data class Verdict(
        val rollback: Boolean,
        val lastSeenSeconds: Long,
        val source: String,
    )

    fun nowSeconds(): Long = System.currentTimeMillis() / 1000

    /**
     * Compares the current wall clock with the sealed anchor. A positive
     * [slackSeconds] tolerates ordinary NTP corrections and timezone changes.
     */
    fun evaluate(slackSeconds: Long = SLACK_SECONDS): Verdict {
        val sealed = prefs.getString(KEY_ANCHOR, null)
        if (sealed == null) {
            return Verdict(rollback = false, lastSeenSeconds = 0L, source = "first-run")
        }
        val payload = keyStore.openValue(sealed)
        if (payload == null) {
            // Ciphertext present but unreadable: somebody edited the prefs, or
            // the Keystore key is gone (restore on another device). Treat as
            // tampering rather than as a fresh install.
            return Verdict(rollback = true, lastSeenSeconds = 0L, source = "seal-invalid")
        }
        val parts = payload.split("|")
        val wall = parts.getOrNull(0)?.toLongOrNull() ?: 0L
        val mono = parts.getOrNull(1)?.toLongOrNull() ?: 0L
        val counter = parts.getOrNull(2)?.toLongOrNull() ?: 0L

        val currentWall = nowSeconds()
        val currentMono = SystemClock.elapsedRealtime() / 1000
        if (currentWall + slackSeconds < wall) {
            return Verdict(rollback = true, lastSeenSeconds = wall, source = "wall")
        }
        // Same boot session (monotonic clock did not go backwards): a device
        // reboot legitimately resets elapsedRealtime, so only compare when the
        // current uptime is at least the recorded one.
        if (currentMono >= mono && currentMono + slackSeconds < mono) {
            return Verdict(rollback = true, lastSeenSeconds = wall, source = "monotonic")
        }
        if (counter < 0) {
            return Verdict(rollback = true, lastSeenSeconds = wall, source = "counter")
        }
        return Verdict(rollback = false, lastSeenSeconds = maxOf(wall, currentWall), source = "ok")
    }

    /** Records a successful check: seals wall clock, uptime and a counter. */
    fun recordSuccess() {
        val previous = readPayload()
        val counter = (previous?.split("|")?.getOrNull(2)?.toLongOrNull() ?: 0L) + 1
        val payload = buildString {
            append(nowSeconds())
            append('|').append(SystemClock.elapsedRealtime() / 1000)
            append('|').append(counter)
        }
        val sealed = keyStore.sealValue(payload) ?: return
        prefs.edit().putString(KEY_ANCHOR, sealed).apply()
    }

    /** Last sealed wall-clock time, 0 when nothing is stored. */
    fun lastSeenSeconds(): Long =
        readPayload()?.split("|")?.getOrNull(0)?.toLongOrNull() ?: 0L

    private fun readPayload(): String? =
        prefs.getString(KEY_ANCHOR, null)?.let { keyStore.openValue(it) }

    companion object {
        private const val PREFS = "scanner_licence"
        private const val KEY_ANCHOR = "clock_anchor"
        private const val SLACK_SECONDS = 120L
    }
}
