package com.scanner.app.security

import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

/**
 * SPKI pinning for the licence server.
 *
 * Lucky Patcher's "emulate billing" works by proxying the app's traffic through
 * a local CA (mitmproxy, HTTP Toolkit, its own billing proxy). Certificate
 * pinning defeats that: the pinned set below contains only the SHA-256 of the
 * public keys actually deployed on the licence host, so a user-installed CA is
 * rejected even when Android itself trusts it.
 *
 * Pins are SPKI (not leaf-certificate) hashes so routine certificate renewal
 * keeps working as long as the key pair stays the same. A backup pin is
 * included for key rotation.
 *
 * Rotation procedure: ship a build containing BOTH the old and the new pin,
 * wait for adoption, then drop the old one.
 */
object CertificatePinning {

    /**
     * Base64 SHA-256 of SubjectPublicKeyInfo. Filled from the deployment's
     * certificate; an empty set means "use the platform trust store" (debug
     * builds and local licence-server development only).
     */
    private val PINS: Set<String> = setOf(
        // licence.monoscan.app — production key
        // "XXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXXX=",
        // licence-backup.monoscan.app — rotation key
        // "YYYYYYYYYYYYYYYYYYYYYYYYYYYYYYYYYYYYYYYYYYY=",
    )

    /** True when a pin set is compiled in, i.e. pinning is actually enforced. */
    val isEnforced: Boolean get() = PINS.isNotEmpty()

    private val trustManager: X509TrustManager = PinnedTrustManager(PINS)

    /** SSLSocketFactory to pass into HttpsURLConnection. */
    fun socketFactory(): SSLSocketFactory {
        if (!isEnforced) {
            return SSLContext.getDefault().socketFactory
        }
        val context = SSLContext.getInstance("TLS")
        context.init(null, arrayOf<TrustManager>(trustManager), null)
        return context.socketFactory
    }

    fun trustManager(): X509TrustManager = trustManager

    /** Test/tooling seam: pin set for a host, without recompiling. */
    fun verifyPin(certificate: X509Certificate, pins: Set<String> = PINS): Boolean {
        val spki = MessageDigest.getInstance("SHA-256")
            .digest(certificate.publicKey.encoded)
        val pin = android.util.Base64.encodeToString(spki, android.util.Base64.NO_WRAP)
        return pins.isEmpty() || pins.contains(pin)
    }

    private class PinnedTrustManager(private val pins: Set<String>) : X509TrustManager {

        override fun checkClientTrusted(chain: Array<X509Certificate>?, authType: String?) {
            throw CertificateException("client certificates are not used")
        }

        override fun checkServerTrusted(chain: Array<X509Certificate>?, authType: String?) {
            if (chain.isNullOrEmpty()) throw CertificateException("empty certificate chain")
            if (pins.isEmpty()) {
                // No pin compiled in: still require a well-formed chain.
                chain[0].checkValidity()
                return
            }
            val leaf = chain[0]
            leaf.checkValidity()
            if (!verifyPin(leaf)) {
                // Deliberately vague: do not tell a MITM proxy which side failed.
                throw CertificateException("certificate pin mismatch")
            }
        }

        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
    }
}
