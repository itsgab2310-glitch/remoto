package app.remoto.protocol.androidtv

import app.remoto.core.model.TvError
import app.remoto.core.model.TvException
import app.remoto.protocol.androidtv.proto.pairing.Configuration
import app.remoto.protocol.androidtv.proto.pairing.Options
import app.remoto.protocol.androidtv.proto.pairing.OuterMessage
import app.remoto.protocol.androidtv.proto.pairing.PairingRequest
import app.remoto.protocol.androidtv.proto.pairing.Secret
import com.google.protobuf.ByteString
import com.google.protobuf.InvalidProtocolBufferException
import java.io.EOFException
import java.io.IOException
import java.security.interfaces.RSAPublicKey
import javax.net.ssl.SSLSocket

/**
 * One pairing ("polo") exchange on port 6467. Strictly request/response, so there is no reader
 * coroutine: every call blocks (run it on an IO dispatcher) and is bounded by the socket's read
 * timeout. Failures surface as [TvException].
 */
internal class PairingSession(private val socket: SSLSocket, private val clientName: String) {
    /** The TV's key, part of the pairing secret. */
    val serverPublicKey: RSAPublicKey = socket.peerCertificate().publicKey as? RSAPublicKey
        ?: throw TvException(TvError.Protocol("TV certificate does not carry an RSA key"))

    /** Fingerprint of the certificate the TV presented on the pairing channel. */
    val serverFingerprint: String = socket.peerFingerprint()

    /** Runs request → options → configuration; afterwards the TV shows the code. */
    fun start() {
        exchange(message { setPairingRequest(PairingRequest.newBuilder().setServiceName(SERVICE_NAME).setClientName(clientName)) })
            .expect("pairing_request_ack") { it.hasPairingRequestAck() }
        val hexEncoding = Options.Encoding.newBuilder()
            .setType(Options.Encoding.EncodingType.ENCODING_TYPE_HEXADECIMAL)
            .setSymbolLength(PairingSecret.CODE_LENGTH)
        exchange(
            message {
                setOptions(Options.newBuilder().addInputEncodings(hexEncoding).setPreferredRole(Options.RoleType.ROLE_TYPE_INPUT))
            },
        ).expect("options") { it.hasOptions() }
        exchange(
            message {
                setConfiguration(Configuration.newBuilder().setEncoding(hexEncoding).setClientRole(Options.RoleType.ROLE_TYPE_INPUT))
            },
        ).expect("configuration_ack") { it.hasConfigurationAck() }
    }

    /** Sends the secret derived from the code; returns once the TV acknowledged it. */
    fun sendSecret(secret: ByteArray) {
        exchange(message { setSecret(Secret.newBuilder().setSecret(ByteString.copyFrom(secret))) })
            .expect("secret_ack") { it.hasSecretAck() }
    }

    fun close() = socket.closeQuietly()

    private fun exchange(request: OuterMessage): OuterMessage {
        val response = try {
            MessageFraming.write(socket.outputStream, request.toByteArray())
            OuterMessage.parseFrom(MessageFraming.read(socket.inputStream))
        } catch (e: InvalidProtocolBufferException) {
            throw TvException(TvError.Protocol("Malformed pairing message"), cause = e)
        } catch (e: IOException) {
            // The TV drops the connection when the user cancels or the pairing window closes.
            val error = if (e is EOFException) TvError.PairingRejected else e.toTvError(TvError.PairingRejected)
            throw TvException(error, "Pairing connection failed", e)
        }
        when (response.status) {
            STATUS_OK -> return response
            OuterMessage.Status.STATUS_BAD_SECRET.number -> throw TvException(TvError.PairingRejected, "TV rejected the code")
            else -> throw TvException(TvError.Protocol("Pairing failed with status ${response.status}"))
        }
    }

    private inline fun OuterMessage.expect(name: String, predicate: (OuterMessage) -> Boolean) {
        if (!predicate(this)) throw TvException(TvError.Protocol("Expected $name from TV"))
    }

    private inline fun message(block: OuterMessage.Builder.() -> Unit): OuterMessage =
        OuterMessage.newBuilder().setProtocolVersion(PROTOCOL_VERSION).setStatus(STATUS_OK).apply(block).build()

    private companion object {
        const val PROTOCOL_VERSION = 2
        const val SERVICE_NAME = "atvremote"
        val STATUS_OK = OuterMessage.Status.STATUS_OK.number
    }
}
