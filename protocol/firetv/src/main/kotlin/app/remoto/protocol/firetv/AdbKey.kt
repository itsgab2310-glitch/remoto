package app.remoto.protocol.firetv

import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.interfaces.RSAPublicKey
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Base64
import javax.crypto.Cipher

/**
 * The RSA-2048 identity ADB uses to authenticate this app to the Fire TV, in the same text formats as the
 * `adbkey` / `adbkey.pub` files of the Android SDK (so a key can be inspected or reused with standard tools).
 *
 * @property privateKeyPem PKCS#8 PEM (`-----BEGIN PRIVATE KEY-----`).
 * @property publicKeyText ADB public key: Base64 of the `RSAPublicKey` struct adbd expects, a space and a comment.
 *   This is what the Fire TV fingerprints in its "Allow USB debugging?" prompt.
 */
internal class AdbKey private constructor(
    private val privateKey: PrivateKey,
    val privateKeyPem: String,
    val publicKeyText: String,
) {
    /** `AUTH(RSAPUBLICKEY)` payload: the public key text, NUL-terminated. */
    val publicKeyPayload: ByteArray get() = publicKeyText.encodeToByteArray() + 0

    /**
     * Signs an `AUTH(TOKEN)` challenge the way adbd verifies it: PKCS#1 v1.5 type-1 padding around a SHA-1
     * DigestInfo whose "digest" is the raw token (adbd calls `RSA_verify(NID_sha1, token, …)`).
     * Raw RSA (`NoPadding`) with the padding built here works identically on the JVM and on Android.
     */
    fun sign(token: ByteArray): ByteArray {
        require(token.size <= KEY_BYTES - SHA1_DIGEST_INFO.size - 11) { "Token too long: ${token.size}" }
        val block = ByteArray(KEY_BYTES)
        val tokenStart = KEY_BYTES - token.size
        val digestInfoStart = tokenStart - SHA1_DIGEST_INFO.size
        block[0] = 0x00
        block[1] = 0x01
        block.fill(0xFF.toByte(), fromIndex = 2, toIndex = digestInfoStart - 1)
        block[digestInfoStart - 1] = 0x00
        SHA1_DIGEST_INFO.copyInto(block, digestInfoStart)
        token.copyInto(block, tokenStart)
        val cipher = Cipher.getInstance("RSA/ECB/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, privateKey)
        return cipher.doFinal(block)
    }

    companion object {
        private const val KEY_BITS = 2048
        private const val KEY_BYTES = KEY_BITS / 8
        private const val KEY_WORDS = KEY_BYTES / 4
        private const val PEM_HEADER = "-----BEGIN PRIVATE KEY-----"
        private const val PEM_FOOTER = "-----END PRIVATE KEY-----"

        /** Comment appended to the public key, as `user@host` in `adbkey.pub`. Contains nothing identifying. */
        const val KEY_COMMENT = "remoto@android"

        /** ASN.1 DigestInfo prefix for SHA-1 (RFC 8017 §9.2, note 1). */
        private val SHA1_DIGEST_INFO = byteArrayOf(
            0x30, 0x21, 0x30, 0x09, 0x06, 0x05, 0x2b, 0x0e, 0x03, 0x02, 0x1a, 0x05, 0x00, 0x04, 0x14,
        )

        /** Generates a fresh key (a few hundred ms on a phone: call it off the main thread, once per install). */
        fun generate(): AdbKey {
            val pair = KeyPairGenerator.getInstance("RSA").apply { initialize(KEY_BITS) }.generateKeyPair()
            val pem = buildString {
                appendLine(PEM_HEADER)
                appendLine(Base64.getMimeEncoder(64, "\n".toByteArray()).encodeToString(pair.private.encoded))
                append(PEM_FOOTER)
            }
            val publicText = Base64.getEncoder().encodeToString(adbPublicKeyStruct(pair.public as RSAPublicKey)) +
                " " + KEY_COMMENT
            return AdbKey(pair.private, pem, publicText)
        }

        /** Restores a key saved with [privateKeyPem] / [publicKeyText]; `null` when either is malformed. */
        fun parse(privateKeyPem: String, publicKeyText: String): AdbKey? = try {
            val der = Base64.getDecoder().decode(
                privateKeyPem.replace(PEM_HEADER, "").replace(PEM_FOOTER, "").replace(Regex("\\s+"), ""),
            )
            val privateKey = KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(der))
            val struct = Base64.getDecoder().decode(publicKeyText.substringBefore(' '))
            if (struct.size != STRUCT_SIZE) null else AdbKey(privateKey, privateKeyPem, publicKeyText)
        } catch (e: IllegalArgumentException) {
            null
        } catch (e: java.security.GeneralSecurityException) {
            null
        }

        private const val STRUCT_SIZE = 4 + 4 + KEY_BYTES + KEY_BYTES + 4

        /**
         * adbd's `RSAPublicKey` struct (little endian): `len` (modulus size in 32-bit words), `n0inv` (−1/n[0] mod 2³²),
         * `n[len]`, `rr[len]` (R² mod n with R = 2^2048) and `exponent`.
         */
        internal fun adbPublicKeyStruct(key: RSAPublicKey): ByteArray {
            val n = key.modulus
            val r32 = BigInteger.ONE.shiftLeft(32)
            val n0inv = n.mod(r32).modInverse(r32).negate().mod(r32)
            val rr = BigInteger.ONE.shiftLeft(KEY_BITS).modPow(BigInteger.valueOf(2), n)
            val buffer = ByteBuffer.allocate(STRUCT_SIZE).order(ByteOrder.LITTLE_ENDIAN)
            buffer.putInt(KEY_WORDS)
            buffer.putInt(n0inv.toInt())
            putWords(buffer, n)
            putWords(buffer, rr)
            buffer.putInt(key.publicExponent.toInt())
            return buffer.array()
        }

        private fun putWords(buffer: ByteBuffer, value: BigInteger) {
            val mask = BigInteger.ONE.shiftLeft(32) - BigInteger.ONE
            for (i in 0 until KEY_WORDS) buffer.putInt(value.shiftRight(32 * i).and(mask).toInt())
        }
    }
}
