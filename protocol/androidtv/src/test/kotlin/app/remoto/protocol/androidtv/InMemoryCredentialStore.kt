package app.remoto.protocol.androidtv

import app.remoto.core.model.CredentialStore
import java.util.concurrent.ConcurrentHashMap

/** Test double for the encrypted store implemented in `core:data`. */
class InMemoryCredentialStore : CredentialStore {
    private val values = ConcurrentHashMap<Pair<String, String>, ByteArray>()

    val keys: Set<Pair<String, String>> get() = values.keys.toSet()

    override suspend fun get(scope: String, key: String): ByteArray? = values[scope to key]?.copyOf()

    override suspend fun put(scope: String, key: String, value: ByteArray) {
        values[scope to key] = value.copyOf()
    }

    override suspend fun remove(scope: String, key: String) {
        values.remove(scope to key)
    }
}
