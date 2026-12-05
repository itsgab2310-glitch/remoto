package app.remoto.protocol.firetv

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.Test
import java.math.BigInteger
import kotlin.random.Random

class AdbKeyTest {
    private val key = AdbKey.generate()

    @Test
    fun `public key is adbd's RSAPublicKey struct plus a neutral comment`() {
        assertThat(key.publicKeyText).endsWith(" ${AdbKey.KEY_COMMENT}")
        val struct = AdbTestKeys.decodeStruct(key.publicKeyText)
        assertThat(struct.words).isEqualTo(64)
        assertThat(struct.exponent).isEqualTo(65537)
        assertThat(struct.n.bitLength()).isEqualTo(2048)
        val r32 = BigInteger.ONE.shiftLeft(32)
        // n0inv = -1 / n[0] mod 2^32
        assertThat(struct.n.mod(r32).multiply(BigInteger.valueOf(struct.n0inv)).mod(r32))
            .isEqualTo(r32 - BigInteger.ONE)
        // rr = (2^2048)^2 mod n
        assertThat(struct.rr).isEqualTo(BigInteger.ONE.shiftLeft(4096).mod(struct.n))
    }

    @Test
    fun `payload is the public key text NUL-terminated`() {
        val payload = key.publicKeyPayload
        assertThat(payload.last()).isEqualTo(0.toByte())
        assertThat(payload.copyOf(payload.size - 1).decodeToString()).isEqualTo(key.publicKeyText)
    }

    @Test
    fun `signature verifies the way adbd checks it`() {
        val token = Random.nextBytes(20)
        val signature = key.sign(token)
        assertThat(signature.size).isEqualTo(256)
        assertThat(AdbTestKeys.verify(key.publicKeyText, token, signature)).isTrue()
        assertThat(AdbTestKeys.verify(key.publicKeyText, Random.nextBytes(20), signature)).isFalse()
        assertThat(AdbTestKeys.verify(AdbKey.generate().publicKeyText, token, signature)).isFalse()
    }

    @Test
    fun `parse restores a saved key and rejects garbage`() {
        val restored = AdbKey.parse(key.privateKeyPem, key.publicKeyText)!!
        val token = Random.nextBytes(20)
        assertThat(AdbTestKeys.verify(key.publicKeyText, token, restored.sign(token))).isTrue()
        assertThat(key.privateKeyPem).startsWith("-----BEGIN PRIVATE KEY-----")
        assertThat(AdbKey.parse("not a key", key.publicKeyText)).isNull()
        assertThat(AdbKey.parse(key.privateKeyPem, "AAAA remoto@android")).isNull()
        assertThat(AdbKey.parse(key.privateKeyPem, "!!! x")).isNull()
    }

    @Test
    fun `key store generates once, persists and reloads the same key`() = runTest {
        val credentials = InMemoryCredentialStore()
        val first = AdbKeyStore(credentials).key()

        assertThat(credentials.keys).containsExactly(
            AdbKeyStore.SCOPE to AdbKeyStore.KEY_PRIVATE,
            AdbKeyStore.SCOPE to AdbKeyStore.KEY_PUBLIC,
        )
        assertThat(credentials.get("firetv", "adb_public_key")!!.decodeToString()).isEqualTo(first.publicKeyText)

        val reloaded = AdbKeyStore(credentials).key()
        assertThat(reloaded.publicKeyText).isEqualTo(first.publicKeyText)
        assertThat(reloaded.privateKeyPem).isEqualTo(first.privateKeyPem)
    }

    @Test
    fun `key store regenerates when the stored key is corrupt`() = runTest {
        val credentials = InMemoryCredentialStore()
        val first = AdbKeyStore(credentials).key()
        credentials.put(AdbKeyStore.SCOPE, AdbKeyStore.KEY_PRIVATE, "garbage".encodeToByteArray())

        val replaced = AdbKeyStore(credentials).key()

        assertThat(replaced.publicKeyText).isNotEqualTo(first.publicKeyText)
        assertThat(AdbKeyStore(credentials).key().publicKeyText).isEqualTo(replaced.publicKeyText)
    }

    @Test
    fun `wiped key is not resurrected from the in-memory cache`() = runTest {
        val credentials = InMemoryCredentialStore()
        val store = AdbKeyStore(credentials)
        val first = store.key()
        assertThat(store.key()).isSameInstanceAs(first)

        // The last Fire TV was forgotten: the app removed the shared scope.
        credentials.remove(AdbKeyStore.SCOPE, AdbKeyStore.KEY_PRIVATE)
        credentials.remove(AdbKeyStore.SCOPE, AdbKeyStore.KEY_PUBLIC)

        val second = store.key()
        assertThat(second.publicKeyText).isNotEqualTo(first.publicKeyText)
        assertThat(credentials.get(AdbKeyStore.SCOPE, AdbKeyStore.KEY_PUBLIC)!!.decodeToString()).isEqualTo(second.publicKeyText)
    }
}
