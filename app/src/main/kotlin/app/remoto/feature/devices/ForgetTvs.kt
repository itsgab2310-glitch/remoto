package app.remoto.feature.devices

import app.remoto.core.connection.TvSessionManager
import app.remoto.core.data.TvRepository
import app.remoto.core.data.macro.MacroRepository
import app.remoto.core.data.network.NetworkMemory
import app.remoto.core.data.settings.SettingsRepository
import app.remoto.core.model.CredentialStore
import app.remoto.core.model.TvDevice
import app.remoto.core.model.TvProtocol
import app.remoto.feature.sleep.SleepTimer
import kotlinx.coroutines.flow.first
import javax.inject.Inject

/**
 * Deletes saved TVs together with everything tied to them: the live session, the selection, the per-TV secrets
 * (Android TV scope `androidtv/<id>`, Bravia scope `bravia:<id>`), the remembered home network, a sleep timer aimed
 * at it and the scenes bound to it (they fall back to the selected TV). Once no TV of a family is left, the shared
 * identity of that family (Fire TV ADB key, Android TV client certificate) is removed too.
 *
 * Widgets, tiles and dynamic shortcuts observe the repositories and refresh on their own.
 */
class ForgetTvs @Inject constructor(
    private val tvRepository: TvRepository,
    private val credentials: CredentialStore,
    private val sessionManager: TvSessionManager,
    private val settings: SettingsRepository,
    private val networkMemory: NetworkMemory,
    private val macros: MacroRepository,
    private val sleepTimer: SleepTimer,
) {
    /**
     * Forgets the TV [id]. With [pruneSharedIdentities] `false` the shared identities are left alone (a backup
     * restore calls [pruneSharedIdentities] itself once the restored TVs are saved).
     */
    suspend fun forget(id: String, pruneSharedIdentities: Boolean = true) {
        val device = tvRepository.get(id)
        if (sessionManager.device.value?.id == id) sessionManager.clearSelection()
        if (settings.selectedDeviceId.first() == id) settings.setSelectedDeviceId(null)
        if (sleepTimer.state.first()?.deviceId == id) sleepTimer.cancel()
        tvRepository.delete(id)
        credentialScopes(id).forEach { credentials.removeScope(it) }
        networkMemory.forget(id)
        macros.getAll().filter { it.deviceId == id }.forEach { macros.save(it.copy(deviceId = null)) }
        if (pruneSharedIdentities && device != null) pruneSharedIdentities(listOf(device))
    }

    /**
     * Drops the stored pairing secrets of [id] but keeps the saved TV, e.g. when a restored backup moves it to a
     * different address: secrets must never be sent to a host they were not issued by.
     */
    suspend fun forgetCredentials(id: String) {
        if (sessionManager.device.value?.id == id) sessionManager.clearSelection()
        credentialScopes(id).forEach { credentials.removeScope(it) }
    }

    /** Forgets every saved TV, shared identities included. */
    suspend fun forgetAll() {
        val all = tvRepository.devices.first()
        all.forEach { forget(it.id, pruneSharedIdentities = false) }
        credentials.removeScope(FIRE_TV_SCOPE)
        credentials.removeScope(ANDROID_TV_SCOPE)
    }

    /** Removes the shared identities the [forgotten] TVs used that no saved TV needs any more. */
    suspend fun pruneSharedIdentities(forgotten: Collection<TvDevice>) {
        val used = forgotten.flatMapTo(mutableSetOf()) { sharedScopes(it) }
        if (used.isEmpty()) return
        val stillNeeded = tvRepository.devices.first().flatMapTo(mutableSetOf()) { sharedScopes(it) }
        (used - stillNeeded).sorted().forEach { credentials.removeScope(it) }
    }

    internal companion object {
        /** Shared Fire TV ADB key (`AdbKeyStore.SCOPE`): every Fire TV trusts it, so it goes with the last one. */
        const val FIRE_TV_SCOPE = "firetv"

        /** Shared Android TV client certificate (`CredentialKeys.SCOPE`). */
        const val ANDROID_TV_SCOPE = "androidtv"

        /** Per-device scopes only. */
        fun credentialScopes(id: String) = listOf("androidtv/$id", "bravia:$id")

        /** The shared identities [device] relies on (a Sony Google TV also speaks Android TV Remote v2). */
        fun sharedScopes(device: TvDevice): Set<String> = buildSet {
            val protocols = listOf(device.protocol) + device.secondaryProtocols
            if (TvProtocol.FIRE_TV in protocols) add(FIRE_TV_SCOPE)
            if (TvProtocol.ANDROID_TV_REMOTE_V2 in protocols) add(ANDROID_TV_SCOPE)
        }
    }
}
