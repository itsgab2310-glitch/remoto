package app.remoto.protocol.androidtv

import app.remoto.protocol.androidtv.proto.pairing.ConfigurationAck
import app.remoto.protocol.androidtv.proto.pairing.Options
import app.remoto.protocol.androidtv.proto.pairing.OuterMessage
import app.remoto.protocol.androidtv.proto.pairing.PairingRequestAck
import app.remoto.protocol.androidtv.proto.pairing.SecretAck
import app.remoto.protocol.androidtv.proto.remote.RemoteAppInfo
import app.remoto.protocol.androidtv.proto.remote.RemoteConfigure
import app.remoto.protocol.androidtv.proto.remote.RemoteDeviceInfo
import app.remoto.protocol.androidtv.proto.remote.RemoteImeKeyInject
import app.remoto.protocol.androidtv.proto.remote.RemoteMessage
import app.remoto.protocol.androidtv.proto.remote.RemoteSetActive
import app.remoto.protocol.androidtv.proto.remote.RemoteSetVolumeLevel
import app.remoto.protocol.androidtv.proto.remote.RemoteStart
import app.remoto.protocol.androidtv.proto.remote.RemoteTextFieldStatus
import com.google.protobuf.ByteString
import java.io.Closeable
import java.math.BigInteger
import java.net.InetAddress
import java.net.Socket
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.security.interfaces.RSAPublicKey
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLEngine
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509ExtendedTrustManager

/**
 * An in-process Android TV: TLS server sockets with their own self-signed certificate speaking the
 * real framing and protobuf messages of the pairing (polo) and remote channels.
 */
class FakeAndroidTvServer(
    /** Fingerprints of client certificates the remote channel accepts (filled by successful pairing). */
    val authorizedClients: MutableSet<String> = ConcurrentHashMap.newKeySet(),
) : Closeable {
    private val identity = ClientIdentity.generate("FakeAndroidTv")
    val publicKey: RSAPublicKey get() = identity.publicKey
    val fingerprint: String = identity.certificate.sha256Fingerprint()

    /** Feature bits announced in remote_configure. */
    var features = 0x3FF
    var initialStarted = true
    var initialVolume: RemoteSetVolumeLevel = volumeLevel(level = 10, max = 100, muted = false)

    /** (ime counter, field counter) sent in a remote_ime_key_inject during set-up, if set. */
    var imeCounters: Pair<Int, Int>? = null

    val pairingCodes = LinkedBlockingQueue<String>()
    val clientConfigures = LinkedBlockingQueue<RemoteConfigure>()
    val clientSetActive = LinkedBlockingQueue<RemoteSetActive>()
    val pongs = LinkedBlockingQueue<Int>()

    /** Everything else the client sent on the remote channel. */
    val received = LinkedBlockingQueue<RemoteMessage>()

    private val remoteClients = CopyOnWriteArrayList<SSLSocket>()
    private val random = SecureRandom()

    private val pairingServer = serverSocket(AcceptAllClients)
    private val remoteServer = serverSocket(AuthorizedClientsOnly())

    val pairingPort: Int get() = pairingServer.localPort
    val remotePort: Int get() = remoteServer.localPort

    init {
        acceptLoop(pairingServer, ::servePairing)
        acceptLoop(remoteServer, ::serveRemote)
    }

    /** Sends [message] to every connected remote client. */
    fun send(message: RemoteMessage) = remoteClients.forEach { write(it, message.toByteArray()) }

    /** Abruptly drops all remote connections, like a TV being unplugged. */
    fun dropRemoteClients() = remoteClients.forEach { it.close() }

    fun awaitReceived(): RemoteMessage = checkNotNull(received.poll(5, TimeUnit.SECONDS)) { "Nothing received" }

    override fun close() {
        pairingServer.close()
        remoteServer.close()
        dropRemoteClients()
    }

    private fun servePairing(socket: SSLSocket) {
        socket.startHandshake()
        val client = socket.session.peerCertificates[0] as X509Certificate
        check(readPairing(socket).hasPairingRequest())
        writePairing(socket, pairingOk().setPairingRequestAck(PairingRequestAck.newBuilder().setServerName("FakeTV")))
        val options = readPairing(socket).options
        check(options.inputEncodingsList.single().type == Options.Encoding.EncodingType.ENCODING_TYPE_HEXADECIMAL)
        writePairing(socket, pairingOk().setOptions(options))
        val configuration = readPairing(socket).configuration
        check(configuration.encoding.symbolLength == 6)
        writePairing(socket, pairingOk().setConfigurationAck(ConfigurationAck.getDefaultInstance()))

        val nonce = ByteArray(2).also(random::nextBytes)
        val expected = independentSecret(client.publicKey as RSAPublicKey, publicKey, nonce)
        pairingCodes.put((byteArrayOf(expected[0]) + nonce).toHex().uppercase())

        val secret = readPairing(socket).secret.secret.toByteArray()
        if (secret.contentEquals(expected)) {
            authorizedClients += client.sha256Fingerprint()
            writePairing(socket, pairingOk().setSecretAck(SecretAck.newBuilder().setSecret(ByteString.copyFrom(secret))))
        } else {
            writePairing(socket, OuterMessage.newBuilder().setProtocolVersion(2).setStatus(OuterMessage.Status.STATUS_BAD_SECRET.number))
        }
    }

    private fun serveRemote(socket: SSLSocket) {
        socket.startHandshake() // Fails (alert to the client) for unauthorized client certificates.
        remoteClients += socket
        writeRemote(
            socket,
            RemoteMessage.newBuilder().setRemoteConfigure(
                RemoteConfigure.newBuilder().setCode1(features)
                    .setDeviceInfo(RemoteDeviceInfo.newBuilder().setVendor("Sony").setModel("BRAVIA 4K VH22")),
            ).build(),
        )
        clientConfigures.put(readRemote(socket).remoteConfigure)
        writeRemote(socket, RemoteMessage.newBuilder().setRemoteSetActive(RemoteSetActive.getDefaultInstance()).build())
        clientSetActive.put(readRemote(socket).remoteSetActive)
        imeCounters?.let { (ime, field) ->
            writeRemote(
                socket,
                RemoteMessage.newBuilder().setRemoteImeKeyInject(
                    RemoteImeKeyInject.newBuilder()
                        .setAppInfo(RemoteAppInfo.newBuilder().setCounter(ime).setAppPackage("com.google.android.youtube.tv"))
                        .setTextFieldStatus(RemoteTextFieldStatus.newBuilder().setCounterField(field)),
                ).build(),
            )
        }
        // Volume before start so it is known when connect() returns.
        writeRemote(socket, RemoteMessage.newBuilder().setRemoteSetVolumeLevel(initialVolume).build())
        writeRemote(socket, RemoteMessage.newBuilder().setRemoteStart(RemoteStart.newBuilder().setStarted(initialStarted)).build())
        while (true) {
            val message = readRemote(socket)
            if (message.hasRemotePingResponse()) pongs.put(message.remotePingResponse.val1) else received.put(message)
        }
    }

    private fun acceptLoop(server: SSLServerSocket, handler: (SSLSocket) -> Unit) {
        Thread {
            while (!server.isClosed) {
                val socket = try {
                    server.accept() as SSLSocket
                } catch (_: Exception) {
                    return@Thread
                }
                Thread {
                    try {
                        handler(socket)
                    } catch (_: Exception) {
                        // Client went away or was rejected.
                    } finally {
                        remoteClients -= socket
                        socket.close()
                    }
                }.apply { isDaemon = true }.start()
            }
        }.apply { isDaemon = true }.start()
    }

    private fun serverSocket(trust: X509ExtendedTrustManager): SSLServerSocket {
        val password = CharArray(0)
        val keyStore = KeyStore.getInstance("PKCS12").apply {
            load(null, null)
            setKeyEntry("tv", identity.privateKey, password, arrayOf(identity.certificate))
        }
        val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply { init(keyStore, password) }
        val context = SSLContext.getInstance("TLS").apply { init(kmf.keyManagers, arrayOf(trust), null) }
        return (context.serverSocketFactory.createServerSocket(0, 50, InetAddress.getLoopbackAddress()) as SSLServerSocket)
            .apply { needClientAuth = true }
    }

    private fun readPairing(socket: SSLSocket) = OuterMessage.parseFrom(MessageFraming.read(socket.inputStream))
    private fun writePairing(socket: SSLSocket, builder: OuterMessage.Builder) = write(socket, builder.build().toByteArray())
    private fun pairingOk() = OuterMessage.newBuilder().setProtocolVersion(2).setStatus(OuterMessage.Status.STATUS_OK.number)
    private fun readRemote(socket: SSLSocket) = RemoteMessage.parseFrom(MessageFraming.read(socket.inputStream))
    private fun writeRemote(socket: SSLSocket, message: RemoteMessage) = write(socket, message.toByteArray())

    private fun write(socket: Socket, bytes: ByteArray) = synchronized(socket) { MessageFraming.write(socket.outputStream, bytes) }

    private object AcceptAllClients : BaseTrustManager() {
        override fun check(chain: Array<out X509Certificate>?) = Unit
    }

    private inner class AuthorizedClientsOnly : BaseTrustManager() {
        override fun check(chain: Array<out X509Certificate>?) {
            val fingerprint = chain?.firstOrNull()?.sha256Fingerprint()
            if (fingerprint !in authorizedClients) throw CertificateException("Unknown client")
        }
    }

    private abstract class BaseTrustManager : X509ExtendedTrustManager() {
        abstract fun check(chain: Array<out X509Certificate>?)
        override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = check(chain)
        override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?, socket: Socket?) = check(chain)
        override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?, engine: SSLEngine?) = check(chain)
        override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
        override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?, socket: Socket?) = Unit
        override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?, engine: SSLEngine?) = Unit
        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
    }

    companion object {
        fun volumeLevel(level: Int, max: Int, muted: Boolean): RemoteSetVolumeLevel = RemoteSetVolumeLevel.newBuilder()
            .setPlayerModel("BRAVIA")
            .setVolumeLevel(level)
            .setVolumeMax(max)
            .setVolumeMuted(muted)
            .build()

        /**
         * The secret as the TV computes it, written independently from the production code:
         * SHA-256 over the unsigned magnitudes of client n, e, server n, e and the code's nonce.
         */
        fun independentSecret(client: RSAPublicKey, server: RSAPublicKey, nonce: ByteArray): ByteArray {
            val digest = MessageDigest.getInstance("SHA-256")
            for (n in listOf(client.modulus, client.publicExponent, server.modulus, server.publicExponent)) {
                digest.update(magnitude(n))
            }
            digest.update(nonce)
            return digest.digest()
        }

        private fun magnitude(n: BigInteger): ByteArray {
            val hex = n.toString(16).let { if (it.length % 2 == 1) "0$it" else it }
            return ByteArray(hex.length / 2) { hex.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
        }

        fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }
    }
}
