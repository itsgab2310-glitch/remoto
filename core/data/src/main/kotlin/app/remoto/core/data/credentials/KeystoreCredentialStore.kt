package app.remoto.core.data.credentials

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import app.remoto.core.data.di.CredentialsDataStore
import app.remoto.core.model.CredentialStore
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.security.GeneralSecurityException
import java.util.Base64
import javax.inject.Inject
import javax.inject.Singleton

/**
 * [CredentialStore] that keeps AES-GCM encrypted, Base64-encoded values in a dedicated Preferences DataStore.
 *
 * Values that can no longer be decrypted (e.g. the Keystore key was wiped after a device restore) read as
 * `null` and are removed, so adapters simply pair again.
 */
@Singleton
class KeystoreCredentialStore(
    private val dataStore: DataStore<Preferences>,
    private val cipher: CredentialCipher,
    private val cryptoDispatcher: CoroutineDispatcher,
) : CredentialStore {

    @Inject
    constructor(
        @CredentialsDataStore dataStore: DataStore<Preferences>,
        cipher: CredentialCipher,
    ) : this(dataStore, cipher, Dispatchers.Default)

    override suspend fun get(scope: String, key: String): ByteArray? {
        val prefKey = prefKey(scope, key)
        val encoded = dataStore.data.first()[prefKey] ?: return null
        val plain = withContext(cryptoDispatcher) {
            try {
                cipher.decrypt(Base64.getDecoder().decode(encoded), aad(scope, key))
            } catch (_: GeneralSecurityException) {
                null
            } catch (_: IllegalArgumentException) {
                null
            }
        }
        if (plain == null) dataStore.edit { it.remove(prefKey) }
        return plain
    }

    override suspend fun put(scope: String, key: String, value: ByteArray) {
        val encoded = withContext(cryptoDispatcher) {
            Base64.getEncoder().encodeToString(cipher.encrypt(value, aad(scope, key)))
        }
        dataStore.edit { it[prefKey(scope, key)] = encoded }
    }

    override suspend fun remove(scope: String, key: String) {
        dataStore.edit { it.remove(prefKey(scope, key)) }
    }

    override suspend fun removeScope(scope: String) {
        val prefix = slot(scope, key = "")
        dataStore.edit { prefs ->
            prefs.asMap().keys.filter { it.name.startsWith(prefix) }.forEach { prefs.remove(it) }
        }
    }

    /** Length-prefixed so `("a/b", "c")` and `("a", "b/c")` never collide. */
    private fun slot(scope: String, key: String) = "${scope.length}:$scope/$key"

    private fun prefKey(scope: String, key: String) = stringPreferencesKey(slot(scope, key))

    private fun aad(scope: String, key: String) = slot(scope, key).toByteArray(Charsets.UTF_8)
}
