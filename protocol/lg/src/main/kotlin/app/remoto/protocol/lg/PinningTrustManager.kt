package app.remoto.protocol.lg

import okhttp3.OkHttpClient
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import javax.net.ssl.SSLContext
import javax.net.ssl.X509TrustManager

/**
 * Trust-on-first-use for the TV's self-signed certificate on port 3001.
 *
 * With [expected] `null` (nothing pinned yet) any certificate is accepted and its SHA-256 fingerprint is kept in
 * [seen] so the controller can pin it once registration succeeds. With a pin, a different leaf certificate fails
 * the handshake and is reported in [mismatch].
 */
internal class PinningTrustManager(private val expected: String?) : X509TrustManager {
    @Volatile var seen: String? = null
        private set
    @Volatile var mismatch: String? = null
        private set

    override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
        val leaf = chain?.firstOrNull() ?: throw CertificateException("No server certificate")
        val fingerprint = fingerprint(leaf)
        seen = fingerprint
        if (expected != null && !expected.equals(fingerprint, ignoreCase = true)) {
            mismatch = fingerprint
            throw CertificateChangedException(fingerprint).let { CertificateException(it.message, it) }
        }
    }

    override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {
        throw CertificateException("Client certificates are not accepted")
    }

    override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()

    /** A client derived from [base] that trusts the TV through this manager (the TV's CN never matches its IP). */
    fun applyTo(base: OkHttpClient): OkHttpClient {
        val context = SSLContext.getInstance("TLS").apply { init(null, arrayOf(this@PinningTrustManager), SecureRandom()) }
        return base.newBuilder()
            .sslSocketFactory(context.socketFactory, this)
            .hostnameVerifier { _, _ -> true }
            .build()
    }

    companion object {
        /** `AB:CD:...` SHA-256 of the DER certificate. */
        fun fingerprint(certificate: X509Certificate): String =
            MessageDigest.getInstance("SHA-256").digest(certificate.encoded)
                .joinToString(":") { "%02X".format(it) }
    }
}
