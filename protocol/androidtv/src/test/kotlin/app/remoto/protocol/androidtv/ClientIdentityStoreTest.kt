package app.remoto.protocol.androidtv

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.Test
import java.security.interfaces.RSAPublicKey

class ClientIdentityStoreTest {
    private val credentials = InMemoryCredentialStore()

    @Test
    fun `generates a self-signed RSA-2048 certificate once and persists it`() = runTest {
        val first = ClientIdentityStore(credentials, "Remoto").getOrCreate()

        assertThat((first.certificate.publicKey as RSAPublicKey).modulus.bitLength()).isEqualTo(2048)
        assertThat(first.certificate.subjectX500Principal.name).isEqualTo("CN=Remoto")
        assertThat(first.certificate.sigAlgName).isEqualTo("SHA256withRSA")
        first.certificate.verify(first.certificate.publicKey) // self-signed
        first.certificate.checkValidity()
        assertThat(credentials.keys).containsExactly(
            CredentialKeys.SCOPE to CredentialKeys.CLIENT_CERT,
            CredentialKeys.SCOPE to CredentialKeys.CLIENT_KEY,
        )

        // A new store (e.g. after an app restart) loads the same identity instead of generating one.
        val reloaded = ClientIdentityStore(credentials, "Remoto").getOrCreate()
        assertThat(reloaded.certificate.encoded).isEqualTo(first.certificate.encoded)
        assertThat(reloaded.privateKey.encoded).isEqualTo(first.privateKey.encoded)
    }

    @Test
    fun `corrupt stored identity is replaced`() = runTest {
        credentials.put(CredentialKeys.SCOPE, CredentialKeys.CLIENT_CERT, byteArrayOf(1, 2, 3))
        credentials.put(CredentialKeys.SCOPE, CredentialKeys.CLIENT_KEY, byteArrayOf(4, 5, 6))

        val identity = ClientIdentityStore(credentials, "Remoto").getOrCreate()

        assertThat(credentials.get(CredentialKeys.SCOPE, CredentialKeys.CLIENT_CERT)).isEqualTo(identity.certificate.encoded)
    }

    @Test
    fun `wiped identity is not resurrected from the in-memory cache`() = runTest {
        val store = ClientIdentityStore(credentials, "Remoto")
        val first = store.getOrCreate()
        assertThat(store.getOrCreate()).isSameInstanceAs(first)

        // The last Android TV was forgotten: the app removed the shared scope.
        credentials.remove(CredentialKeys.SCOPE, CredentialKeys.CLIENT_CERT)
        credentials.remove(CredentialKeys.SCOPE, CredentialKeys.CLIENT_KEY)

        val second = store.getOrCreate()
        assertThat(second.certificate.encoded).isNotEqualTo(first.certificate.encoded)
        assertThat(credentials.get(CredentialKeys.SCOPE, CredentialKeys.CLIENT_CERT)).isEqualTo(second.certificate.encoded)
    }
}
