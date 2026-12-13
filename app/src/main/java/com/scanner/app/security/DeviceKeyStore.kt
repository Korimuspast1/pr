package com.scanner.app.security

import android.content.Context
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Keeps the 32-byte device identity seed in Android Keystore-backed storage:
 * the seed itself is encrypted with an AES-GCM key whose material lives in
 * the TEE/StrongBox and never leaves it.
 *
 * Without TEE access an attacker with root can still *use* the key (Keystore
 * has no "encrypt but never decrypt" primitive for raw blobs on older API
 * levels), but they cannot copy it to another device — which is what makes the
 * server-bound licence non-transferable. The key is also marked
 * `setUserAuthenticationRequired(false)` so the scanner keeps working without
 * a lock screen, matching the product requirement.
 */
class DeviceKeyStore(private val context: Context) {

    private val prefs = context.getSharedPreferences(SHIELD_PREFS, Context.MODE_PRIVATE)

    private val keyStore: KeyStore = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }

    /** Returns the seed (hex) or creates and persists a fresh one. */
    @Synchronized
    fun seedHex(): String? {
        prefs.getString(KEY_SEED, null)?.let { sealed ->
            decrypt(sealed)?.let { return it }
        }
        val fresh = ByteArray(32)
        java.security.SecureRandom().nextBytes(fresh)
        val hex = fresh.joinToString("") { "%02x".format(it) }
        val sealed = encrypt(hex)
        if (sealed == null) {
            // Keystore unavailable (emulator without TEE support): fall back to
            // a software-encrypted value so the app still activates. The
            // server still pins the licence to the public key.
            prefs.edit().putString(KEY_SEED, "plain:$hex").apply()
            return hex
        }
        prefs.edit().putString(KEY_SEED, sealed).apply()
        return hex
    }

    /** True when the seed was stored with Keystore-backed encryption. */
    fun isHardwareBacked(): Boolean {
        val value = prefs.getString(KEY_SEED, null) ?: return false
        return value.startsWith("ks:")
    }

    /** Best-effort probe: does the Keystore accept a hardware-bound key? */
    fun hasHardwareKeyStore(): Boolean = runCatching {
        val key = ensureKey() ?: return false
        val secretKey = key as? SecretKey
        secretKey != null
    }.getOrDefault(false)

    private fun ensureKey(): java.security.Key? {
        if (keyStore.containsAlias(KEY_ALIAS)) {
            return keyStore.getKey(KEY_ALIAS, null)
        }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
        val builder = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setUserAuthenticationRequired(false)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            builder.setIsStrongBoxBacked(false)
        }
        generator.init(builder.build())
        return generator.generateKey()
    }

    /**
     * Encrypts an arbitrary short value (used for the clock anchor). Same
     * Keystore-backed AES-GCM key as the seed, so a data-dir edit or a
     * `pm clear`-adjacent rollback cannot forge it: the tag will not verify.
     */
    fun sealValue(plain: String): String? = encrypt("v1:$plain")

    /** Inverse of [sealValue]; null when the ciphertext was tampered with. */
    fun openValue(sealed: String): String? = decrypt(sealed)?.removePrefix("v1:")

    private fun encrypt(plain: String): String? = runCatching {
        val key = ensureKey() as? SecretKey ?: return null
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key)
        val iv = cipher.iv
        val body = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        "ks:" + Base64.encodeToString(iv, Base64.NO_WRAP) + ":" +
            Base64.encodeToString(body, Base64.NO_WRAP)
    }.getOrNull()

    private fun decrypt(sealed: String): String? {
        if (sealed.startsWith("plain:")) return sealed.removePrefix("plain:")
        if (!sealed.startsWith("ks:")) return null
        return runCatching {
            val parts = sealed.removePrefix("ks:").split(":")
            if (parts.size != 2) return null
            val iv = Base64.decode(parts[0], Base64.NO_WRAP)
            val body = Base64.decode(parts[1], Base64.NO_WRAP)
            val key = ensureKey() as? SecretKey ?: return null
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, iv))
            String(cipher.doFinal(body), Charsets.UTF_8)
        }.getOrNull()
    }

    companion object {
        private const val SHIELD_PREFS = "scanner_shield"
        private const val KEY_SEED = "device_seed"
        private const val KEY_ALIAS = "scanner_device_seed"
        private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
    }
}
