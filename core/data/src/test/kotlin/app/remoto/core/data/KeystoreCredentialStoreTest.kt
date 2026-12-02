package app.remoto.core.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import app.remoto.core.data.credentials.AesGcmCipher
import app.remoto.core.data.credentials.KeystoreCredentialStore
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

/** Runs under Robolectric to prove the store works on the Android runtime, using a software AES key. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class KeystoreCredentialStoreTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val storeScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private lateinit var file: File
    private lateinit var dataStore: DataStore<Preferences>
    private val key = newKey()

    private fun newKey(): SecretKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

    private fun store(secret: SecretKey = key) =
        KeystoreCredentialStore(dataStore, AesGcmCipher { secret }, Dispatchers.Default)

    @Before
    fun setUp() {
        file = File(tmp.root, "credentials.preferences_pb")
        dataStore = PreferenceDataStoreFactory.create(scope = storeScope) { file }
    }

    @After
    fun tearDown() = storeScope.cancel()

    @Test
    fun `put, get and remove`() = runTest {
        val store = store()
        val secret = byteArrayOf(1, 2, 3, 0, -1)
        assertThat(store.get("androidtv:tv-1", "cert")).isNull()
        store.put("androidtv:tv-1", "cert", secret)
        assertThat(store.get("androidtv:tv-1", "cert")).isEqualTo(secret)
        store.remove("androidtv:tv-1", "cert")
        assertThat(store.get("androidtv:tv-1", "cert")).isNull()
    }

    @Test
    fun `scopes are isolated and keys cannot collide`() = runTest {
        val store = store()
        store.put("a/b", "c", byteArrayOf(1))
        store.put("a", "b/c", byteArrayOf(2))
        assertThat(store.get("a/b", "c")).isEqualTo(byteArrayOf(1))
        assertThat(store.get("a", "b/c")).isEqualTo(byteArrayOf(2))
    }

    @Test
    fun `removeScope wipes only that scope`() = runTest {
        val store = store()
        store.put("androidtv/tv-1", "fp", byteArrayOf(1))
        store.put("androidtv/tv-1", "other", byteArrayOf(2))
        store.put("androidtv/tv-10", "fp", byteArrayOf(3))
        store.put("androidtv", "client_cert", byteArrayOf(4))
        store.removeScope("androidtv/tv-1")
        assertThat(store.get("androidtv/tv-1", "fp")).isNull()
        assertThat(store.get("androidtv/tv-1", "other")).isNull()
        assertThat(store.get("androidtv/tv-10", "fp")).isEqualTo(byteArrayOf(3))
        assertThat(store.get("androidtv", "client_cert")).isEqualTo(byteArrayOf(4))
    }

    @Test
    fun `values are not stored in clear`() = runTest {
        store().put("bravia:tv-1", "psk", "0000-secret-psk".toByteArray())
        val raw = dataStore.data.first().asMap().values.single() as String
        assertThat(raw).doesNotContain("secret")
        assertThat(file.readBytes().toString(Charsets.ISO_8859_1)).doesNotContain("secret")
    }

    @Test
    fun `encryption is randomized`() = runTest {
        val store = store()
        store.put("s", "k", byteArrayOf(7))
        val first = dataStore.data.first().asMap().values.single()
        store.put("s", "k", byteArrayOf(7))
        val second = dataStore.data.first().asMap().values.single()
        assertThat(first).isNotEqualTo(second)
    }

    @Test
    fun `undecryptable values read as null and are dropped`() = runTest {
        store().put("s", "k", byteArrayOf(9))
        val otherKeyStore = store(newKey())
        assertThat(otherKeyStore.get("s", "k")).isNull()
        assertThat(dataStore.data.first().asMap()).isEmpty()
    }

    @Test
    fun `ciphertext moved to another slot is rejected`() = runTest {
        val store = store()
        store.put("s", "k1", byteArrayOf(9))
        val prefs = dataStore.data.first().asMap().entries.single()
        dataStore.edit { it[androidx.datastore.preferences.core.stringPreferencesKey("1:s/k2")] = prefs.value as String }
        assertThat(store.get("s", "k2")).isNull()
        assertThat(store.get("s", "k1")).isEqualTo(byteArrayOf(9))
    }

    @Test
    fun `survives a new store instance on the same file`() = runTest {
        store().put("s", "k", byteArrayOf(4, 2))
        assertThat(store().get("s", "k")).isEqualTo(byteArrayOf(4, 2))
    }
}
