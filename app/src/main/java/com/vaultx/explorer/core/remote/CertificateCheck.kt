package com.vaultx.explorer.core.remote

import android.annotation.SuppressLint
import java.security.KeyStore
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

/**
 * Accepts what Android accepts for [host], and the one certificate the user has confirmed. Servers at home make their
 * own certificates, which nobody else vouches for.
 */
@SuppressLint("CustomX509TrustManager")
internal class CertificateCheck(private val host: String, private val confirmed: String?) : X509TrustManager {
    /** The fingerprint of the certificate that was turned down. */
    @Volatile var rejected: String? = null
        private set

    private val system = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
        .apply { init(null as KeyStore?) }.trustManagers.filterIsInstance<X509TrustManager>().first()

    override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {
        val fingerprint = fingerprint(chain[0])
        if (fingerprint == confirmed) return
        try {
            system.checkServerTrusted(chain, authType)
            if (!isFor(host, chain[0])) throw CertificateException("The certificate is for another server")
        } catch (e: CertificateException) {
            rejected = fingerprint
            throw e
        }
    }

    override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) = throw CertificateException()
    override fun getAcceptedIssuers(): Array<X509Certificate> = system.acceptedIssuers
}

/** SHA-256, written the way servers and browsers show it. */
internal fun fingerprint(certificate: X509Certificate): String =
    MessageDigest.getInstance("SHA-256").digest(certificate.encoded).joinToString(":") { "%02X".format(it) }

internal fun isFor(host: String, certificate: X509Certificate): Boolean = certificate.subjectAlternativeNames.orEmpty().any { entry ->
    val name = entry[1] as? String ?: return@any false
    when (entry[0]) {
        DNS_NAME -> name.equals(host, ignoreCase = true) ||
            name.startsWith("*.") && '.' in host && host.substringAfter('.').equals(name.drop(2), ignoreCase = true)
        IP_ADDRESS -> name.equals(host, ignoreCase = true)
        else -> false
    }
}

private const val DNS_NAME = 2
private const val IP_ADDRESS = 7
