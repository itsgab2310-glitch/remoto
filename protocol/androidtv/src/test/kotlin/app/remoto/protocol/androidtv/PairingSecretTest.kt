package app.remoto.protocol.androidtv

import app.remoto.core.model.TvError
import app.remoto.core.model.TvException
import app.remoto.protocol.androidtv.FakeAndroidTvServer.Companion.toHex
import com.google.common.truth.Truth.assertThat
import org.junit.Assert.assertThrows
import org.junit.Test
import java.math.BigInteger
import java.security.MessageDigest

class PairingSecretTest {
    @Test
    fun `hash matches a hand-built vector with leading zero bytes stripped`() {
        // 0xC0FFEE has its top bit set, so BigInteger.toByteArray() yields 00 C0 FF EE.
        val hash = PairingSecret.hash(
            clientModulus = BigInteger("C0FFEE", 16),
            clientExponent = BigInteger.valueOf(65537),
            serverModulus = BigInteger("ABCDEF01", 16),
            serverExponent = BigInteger.valueOf(3),
            nonce = listOf(0x12, 0x34).map(Int::toByte),
        )

        val input = "C0FFEE" + "010001" + "ABCDEF01" + "03" + "1234"
        val expected = MessageDigest.getInstance("SHA-256")
            .digest(input.chunked(2).map { it.toInt(16).toByte() }.toByteArray())
        assertThat(hash.toHex()).isEqualTo(expected.toHex())
    }

    @Test
    fun `compute accepts a code whose checksum matches, in any letter case`() {
        val client = ClientIdentity.generate("client").publicKey
        val server = ClientIdentity.generate("server").publicKey
        val nonce = byteArrayOf(0x0A, 0xBC.toByte())
        val expected = FakeAndroidTvServer.independentSecret(client, server, nonce)
        val code = (byteArrayOf(expected[0]) + nonce).toHex()

        assertThat(PairingSecret.compute(client, server, code.lowercase()).toHex()).isEqualTo(expected.toHex())
        assertThat(PairingSecret.compute(client, server, " ${code.uppercase()} ").toHex()).isEqualTo(expected.toHex())

        val wrongChecksum = "%02x".format(expected[0].toInt() xor 0x01 and 0xFF) + code.drop(2)
        val error = assertThrows(TvException::class.java) { PairingSecret.compute(client, server, wrongChecksum) }
        assertThat(error.error).isEqualTo(TvError.PairingRejected)
    }

    @Test
    fun `malformed codes are rejected`() {
        val key = ClientIdentity.generate("k").publicKey
        for (code in listOf("", "12345", "1234567", "12345G")) {
            val error = assertThrows(TvException::class.java) { PairingSecret.compute(key, key, code) }
            assertThat(error.error).isEqualTo(TvError.PairingRejected)
        }
    }
}
