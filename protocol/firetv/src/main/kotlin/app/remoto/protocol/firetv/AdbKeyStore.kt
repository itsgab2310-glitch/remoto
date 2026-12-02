package app.remoto.protocol.firetv

import app.remoto.core.model.CredentialStore
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Loads, or generates once and persists, the install-wide [AdbKey].
 *
 * One key serves every Fire TV (like the SDK's `~/.android/adbkey`): each TV asks once to "Always allow" it.
 * It lives under scope [SCOPE], not per device, so forgetting one TV must not remove it.
 */
internal class AdbKeyStore(private val credentialStore: CredentialStore) {
    private val mutex = Mutex()

    @Volatile private var cached: AdbKey? = null

    /** The key, generating and saving it on first use. Does blocking crypto work: call it on an IO dispatcher. */
    suspend fun key(): AdbKey = cached ?: mutex.withLock {
        cached ?: (load() ?: generateAndSave()).also { cached = it }
    }

    private suspend fun load(): AdbKey? {
        val private = credentialStore.get(SCOPE, KEY_PRIVATE)?.decodeToString() ?: return null
        val public = credentialStore.get(SCOPE, KEY_PUBLIC)?.decodeToString() ?: return null
        return AdbKey.parse(private, public)
    }

    private suspend fun generateAndSave(): AdbKey = AdbKey.generate().also {
        credentialStore.put(SCOPE, KEY_PRIVATE, it.privateKeyPem.encodeToByteArray())
        credentialStore.put(SCOPE, KEY_PUBLIC, it.publicKeyText.encodeToByteArray())
    }

    companion object {
        const val SCOPE = "firetv"
        const val KEY_PRIVATE = "adb_private_key"
        const val KEY_PUBLIC = "adb_public_key"
    }
}
