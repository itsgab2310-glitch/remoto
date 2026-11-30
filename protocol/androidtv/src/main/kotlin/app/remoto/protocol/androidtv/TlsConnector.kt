package app.remoto.protocol.androidtv

import app.remoto.core.model.TvError
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.security.MessageDigest
import java.security.Principal
import java.security.PrivateKey
import java.security.cert.X509Certificate
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLEngine
import javax.net.ssl.SSLException
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509ExtendedKeyManager
import javax.net.ssl.X509ExtendedTrustManager

/**
 * Opens mutually authenticated TLS sockets to an Android TV.
 *
 * The TV's certificate is self-signed, so the handshake accepts any server certificate; the caller
 * pins it by fingerprint (trust on first use) once the handshake is done.
 * All methods block and must be called on an IO dispatcher.
 */
internal class TlsConnector(identity: ClientIdentity, private val config: AndroidTvRemoteConfig) {
    private val socketFactory = SSLContext.getInstance("TLS").apply {
        init(arrayOf(SingleIdentityKeyManager(identity)), arrayOf(AcceptAnyServerTrustManager), null)
    }.socketFactory

    /**
     * Connects and completes the TLS handshake. Leaves the socket's read timeout at
     * [AndroidTvRemoteConfig.handshakeTimeout].
     *
     * @throws IOException on any network or TLS failure (see [toTvError]).
     */
    fun open(host: String, port: Int): SSLSocket {
        val plain = Socket()
        try {
            plain.connect(InetSocketAddress(host, port), config.connectTimeout.inWholeMilliseconds.toInt())
            plain.soTimeout = config.handshakeTimeout.inWholeMilliseconds.toInt()
            plain.tcpNoDelay = true
            val socket = socketFactory.createSocket(plain, host, port, true) as SSLSocket
            try {
                socket.startHandshake()
            } catch (e: IOException) {
                // The TV accepted TCP, so a dropped handshake is a TLS-level refusal, not unreachability.
                if (e is SSLException || e is SocketTimeoutException) throw e
                throw SSLHandshakeException("TLS handshake aborted by the TV").apply { initCause(e) }
            }
            return socket
        } catch (e: IOException) {
            plain.closeQuietly()
            throw e
        }
    }
}

/** SHA-256 of the DER encoding of the certificate the TV presented, as lowercase hex. */
internal fun SSLSocket.peerFingerprint(): String = peerCertificate().sha256Fingerprint()

internal fun SSLSocket.peerCertificate(): X509Certificate =
    session.peerCertificates.firstOrNull() as? X509Certificate
        ?: throw SSLException("TV presented no X.509 certificate")

internal fun X509Certificate.sha256Fingerprint(): String =
    MessageDigest.getInstance("SHA-256").digest(encoded).joinToString("") { "%02x".format(it) }

/**
 * Maps a low-level failure to a user-meaningful [TvError].
 *
 * @param tlsFailure error to report when the TLS layer itself failed (handshake alert, bad record).
 *   On the remote channel this means the TV does not (or no longer) recognize our certificate.
 */
internal fun Throwable.toTvError(tlsFailure: TvError): TvError = when (this) {
    is SocketTimeoutException -> TvError.Timeout
    is SSLException -> tlsFailure
    is IOException -> TvError.Unreachable // refused, no route, unknown host, reset, closed
    else -> TvError.Protocol(this::class.java.simpleName + (message?.let { ": $it" } ?: ""))
}

internal fun Socket.closeQuietly() {
    try {
        close()
    } catch (_: IOException) {
        // Nothing useful to do: the socket is being discarded.
    }
}

private class SingleIdentityKeyManager(private val identity: ClientIdentity) : X509ExtendedKeyManager() {
    override fun getClientAliases(keyType: String?, issuers: Array<out Principal>?) = arrayOf(ALIAS)
    override fun chooseClientAlias(keyType: Array<out String>?, issuers: Array<out Principal>?, socket: Socket?) = ALIAS
    override fun chooseEngineClientAlias(keyType: Array<out String>?, issuers: Array<out Principal>?, engine: SSLEngine?) =
        ALIAS
    override fun getServerAliases(keyType: String?, issuers: Array<out Principal>?): Array<String>? = null
    override fun chooseServerAlias(keyType: String?, issuers: Array<out Principal>?, socket: Socket?): String? = null
    override fun getCertificateChain(alias: String?): Array<X509Certificate> = arrayOf(identity.certificate)
    override fun getPrivateKey(alias: String?): PrivateKey = identity.privateKey

    private companion object {
        const val ALIAS = "remoto"
    }
}

/** Accepts the TV's self-signed certificate; pinning happens after the handshake. */
private object AcceptAnyServerTrustManager : X509ExtendedTrustManager() {
    override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
    override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?, socket: Socket?) = Unit
    override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?, engine: SSLEngine?) = Unit
    override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = reject()
    override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?, socket: Socket?) = reject()
    override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?, engine: SSLEngine?) = reject()
    override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()

    private fun reject(): Nothing = throw java.security.cert.CertificateException("Client mode only")
}
