package app.remoto.protocol.firetv

import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.KeyFactory
import java.security.interfaces.RSAPublicKey
import java.security.spec.RSAPublicKeySpec
import java.util.Base64
import javax.crypto.Cipher

/** Test-side decoding/verification of ADB keys, written independently from the production encoder. */
object AdbTestKeys {
    /** The fields of adbd's `RSAPublicKey` struct. */
    class Struct(val words: Int, val n0inv: Long, val n: BigInteger, val rr: BigInteger, val exponent: Int)

    fun decodeStruct(publicKeyText: String): Struct {
        val bytes = Base64.getDecoder().decode(publicKeyText.substringBefore(' '))
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val words = buffer.int
        val n0inv = buffer.int.toLong() and 0xFFFFFFFFL
        fun readNumber(): BigInteger {
            var value = BigInteger.ZERO
            for (i in 0 until words) {
                value = value.or(BigInteger.valueOf(buffer.int.toLong() and 0xFFFFFFFFL).shiftLeft(32 * i))
            }
            return value
        }
        val n = readNumber()
        val rr = readNumber()
        return Struct(words, n0inv, n, rr, buffer.int)
    }

    fun publicKey(publicKeyText: String): RSAPublicKey {
        val struct = decodeStruct(publicKeyText)
        val spec = RSAPublicKeySpec(struct.n, BigInteger.valueOf(struct.exponent.toLong()))
        return KeyFactory.getInstance("RSA").generatePublic(spec) as RSAPublicKey
    }

    /** What adbd checks: PKCS#1 v1.5 type-1 block around the SHA-1 DigestInfo prefix and the raw token. */
    fun verify(publicKeyText: String, token: ByteArray, signature: ByteArray): Boolean {
        val cipher = Cipher.getInstance("RSA/ECB/PKCS1Padding")
        cipher.init(Cipher.DECRYPT_MODE, publicKey(publicKeyText))
        val recovered = try {
            cipher.doFinal(signature)
        } catch (e: java.security.GeneralSecurityException) {
            return false
        }
        return recovered.contentEquals(SHA1_PREFIX + token)
    }

    private val SHA1_PREFIX = byteArrayOf(
        0x30, 0x21, 0x30, 0x09, 0x06, 0x05, 0x2b, 0x0e, 0x03, 0x02, 0x1a, 0x05, 0x00, 0x04, 0x14,
    )
}
