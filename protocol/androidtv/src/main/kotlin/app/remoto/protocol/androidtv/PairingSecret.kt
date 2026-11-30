package app.remoto.protocol.androidtv

import app.remoto.core.model.TvError
import app.remoto.core.model.TvException
import java.math.BigInteger
import java.security.MessageDigest
import java.security.interfaces.RSAPublicKey

/**
 * The pairing secret proves to the TV that the user read the code shown on screen.
 *
 * The TV shows 6 hex digits: the first byte is a checksum (the first byte of the secret), the last
 * two bytes are the nonce. The secret is
 * `SHA-256(clientModulus ‖ clientExponent ‖ serverModulus ‖ serverExponent ‖ nonce)`, each number
 * as unsigned big-endian bytes without leading zero bytes.
 */
internal object PairingSecret {
    const val CODE_LENGTH = 6

    /**
     * Validates [code] and computes the secret to send to the TV.
     *
     * @throws TvException with [TvError.PairingRejected] if the code is malformed or does not match
     *   the checksum (i.e. it was mistyped); the TV is not contacted in that case.
     */
    fun compute(client: RSAPublicKey, server: RSAPublicKey, code: String): ByteArray {
        val normalized = code.trim()
        if (normalized.length != CODE_LENGTH || !normalized.all { it.isHexDigit() }) {
            throw TvException(TvError.PairingRejected, "Pairing code must be $CODE_LENGTH hex characters")
        }
        val codeBytes = normalized.chunked(2).map { it.toInt(16).toByte() }
        val secret = hash(client.modulus, client.publicExponent, server.modulus, server.publicExponent, codeBytes.drop(1))
        if (secret[0] != codeBytes[0]) {
            throw TvException(TvError.PairingRejected, "Pairing code does not match")
        }
        return secret
    }

    fun hash(
        clientModulus: BigInteger,
        clientExponent: BigInteger,
        serverModulus: BigInteger,
        serverExponent: BigInteger,
        nonce: List<Byte>,
    ): ByteArray = MessageDigest.getInstance("SHA-256").run {
        listOf(clientModulus, clientExponent, serverModulus, serverExponent).forEach { update(it.unsignedBytes()) }
        update(nonce.toByteArray())
        digest()
    }

    private fun BigInteger.unsignedBytes(): ByteArray {
        val bytes = toByteArray()
        val firstNonZero = bytes.indexOfFirst { it != 0.toByte() }
        return if (firstNonZero <= 0) bytes else bytes.copyOfRange(firstNonZero, bytes.size)
    }

    private fun Char.isHexDigit() = this in '0'..'9' || this in 'a'..'f' || this in 'A'..'F'
}
