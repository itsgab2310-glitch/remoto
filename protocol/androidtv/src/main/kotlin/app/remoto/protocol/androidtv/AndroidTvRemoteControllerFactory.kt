package app.remoto.protocol.androidtv

import app.remoto.core.model.CredentialStore
import app.remoto.core.model.TvController
import app.remoto.core.model.TvControllerFactory
import app.remoto.core.model.TvDevice
import app.remoto.core.model.TvProtocol
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import javax.inject.Inject

/**
 * Creates [AndroidTvRemoteController]s. All controllers share one client identity (certificate),
 * generated on first use and persisted in the [CredentialStore], so bind this factory as a singleton.
 */
class AndroidTvRemoteControllerFactory(
    private val credentialStore: CredentialStore,
    private val config: AndroidTvRemoteConfig,
    private val ioDispatcher: CoroutineDispatcher,
) : TvControllerFactory {

    /** Production constructor: default ports/timeouts, blocking IO on [Dispatchers.IO]. */
    @Inject
    constructor(credentialStore: CredentialStore) : this(credentialStore, AndroidTvRemoteConfig(), Dispatchers.IO)

    private val identityStore = ClientIdentityStore(credentialStore, config.clientName)

    override val protocol: TvProtocol = TvProtocol.ANDROID_TV_REMOTE_V2

    override fun create(device: TvDevice): TvController =
        AndroidTvRemoteController(device, identityStore, credentialStore, config, ioDispatcher)
}
