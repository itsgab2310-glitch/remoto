package app.remoto.feature.devices

import app.remoto.core.connection.TvSessionManager
import app.remoto.core.data.TvRepository
import app.remoto.core.data.settings.SettingsRepository
import app.remoto.core.model.CredentialStore
import kotlinx.coroutines.flow.first
import javax.inject.Inject

/**
 * Deletes saved TVs together with everything tied to them: the live session, the selection and the
 * per-TV secrets (Android TV scope `androidtv/<id>`, Bravia scope `bravia:<id>`).
 */
class ForgetTvs @Inject constructor(
    private val tvRepository: TvRepository,
    private val credentials: CredentialStore,
    private val sessionManager: TvSessionManager,
    private val settings: SettingsRepository,
) {
    /** Forgets the TV [id]. */
    suspend fun forget(id: String) {
        if (sessionManager.device.value?.id == id) sessionManager.clearSelection()
        if (settings.selectedDeviceId.first() == id) settings.setSelectedDeviceId(null)
        tvRepository.delete(id)
        credentialScopes(id).forEach { credentials.removeScope(it) }
    }

    /**
     * Drops the stored pairing secrets of [id] but keeps the saved TV, e.g. when a restored backup moves it to a
     * different address: secrets must never be sent to a host they were not issued by.
     */
    suspend fun forgetCredentials(id: String) {
        if (sessionManager.device.value?.id == id) sessionManager.clearSelection()
        credentialScopes(id).forEach { credentials.removeScope(it) }
    }

    /** Forgets every saved TV. */
    suspend fun forgetAll() {
        tvRepository.devices.first().forEach { forget(it.id) }
    }

    internal companion object {
        /**
         * Per-device scopes only. Never the shared Fire TV scope `firetv` (`AdbKeyStore.SCOPE`): its ADB key is
         * the identity every Fire TV already trusts, so forgetting one Fire TV must not un-pair the others.
         */
        fun credentialScopes(id: String) = listOf("androidtv/$id", "bravia:$id")
    }
}
