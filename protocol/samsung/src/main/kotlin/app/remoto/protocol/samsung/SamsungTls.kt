package app.remoto.protocol.samsung

import app.remoto.core.model.TvError
import java.io.IOException
import java.io.InterruptedIOException
import java.net.ProtocolException
import java.net.Socket
import java.net.SocketTimeoutException
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLEngine
import javax.net.ssl.SSLException
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.X509ExtendedTrustManager

/** The TV presented a certificate other than the one pinned for it. */
internal class PinMismatchException(val expected: String, val actual: String) :
    CertificateException("TV certificate changed (pinned $expected, got $actual)")

/**
 * Trust-on-first-use for the TV's self-signed certificate: with [expected] `null` any certificate is accepted
 * (and its fingerprint recorded in [observed]); otherwise the handshake fails with [PinMismatchException] unless
 * the leaf certificate's SHA-256 matches — before any HTTP data (and so the token) is sent.
 */
internal class PinningTrustManager(private val expected: String?) : X509ExtendedTrustManager() {
    @Volatile var observed: String? = null
        private set

    private fun check(chain: Array<out X509Certificate>?) {
        val leaf = chain?.firstOrNull() ?: throw CertificateException("TV presented no certificate")
        val fingerprint = leaf.sha256Fingerprint()
        observed = fingerprint
        if (expected != null && !expected.equals(fingerprint, ignoreCase = true)) {
            throw PinMismatchException(expected, fingerprint)
        }
    }

    override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) = check(chain)
    override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?, socket: Socket?) =
        check(chain)
    override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?, engine: SSLEngine?) =
        check(chain)
    override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = reject()
    override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?, socket: Socket?) = reject()
    override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?, engine: SSLEngine?) =
        reject()
    override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()

    fun socketFactory(): SSLSocketFactory =
        SSLContext.getInstance("TLS").apply { init(null, arrayOf(this@PinningTrustManager), null) }.socketFactory

    private fun reject(): Nothing = throw CertificateException("Client mode only")
}

/** SHA-256 of the DER encoding, lowercase hex. */
internal fun X509Certificate.sha256Fingerprint(): String =
    MessageDigest.getInstance("SHA-256").digest(encoded).joinToString("") { "%02x".format(it) }

internal fun Throwable.hasCause(predicate: (Throwable) -> Boolean): Boolean {
    var current: Throwable? = this
    var depth = 0
    while (current != null && depth++ < 16) {
        if (predicate(current)) return true
        current = current.cause
    }
    return false
}

/**
 * Network/TLS failure → [TvError]. A changed certificate means the TV must be paired again; an HTTP 401/403 on the
 * WebSocket upgrade likewise.
 */
internal fun Throwable.toTvError(httpCode: Int? = null): TvError = when {
    hasCause { it is PinMismatchException } -> TvError.PairingRequired
    httpCode == 401 || httpCode == 403 -> TvError.PairingRequired
    this is SocketTimeoutException -> TvError.Timeout
    this is InterruptedIOException && message?.contains("timeout", ignoreCase = true) == true -> TvError.Timeout
    this is SSLException -> TvError.Protocol("TLS: ${message ?: this::class.java.simpleName}")
    this is ProtocolException -> TvError.Protocol(message ?: "WebSocket upgrade refused")
    this is IOException -> TvError.Unreachable
    else -> TvError.Protocol(this::class.java.simpleName + (message?.let { ": $it" } ?: ""))
}
