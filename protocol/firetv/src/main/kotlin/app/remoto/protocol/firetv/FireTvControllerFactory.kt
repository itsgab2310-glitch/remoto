package app.remoto.protocol.firetv

import app.remoto.core.model.CredentialStore
import app.remoto.core.model.TvControllerFactory
import app.remoto.core.model.TvDevice
import app.remoto.core.model.TvProtocol
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.time.Duration.Companion.seconds

/**
 * Creates [FireTvController]s for [TvProtocol.FIRE_TV] (ADB, default port [FireTvController.DEFAULT_PORT];
 * [TvDevice.port] overrides it). All controllers share the install-wide ADB key stored in [CredentialStore]
 * under scope `firetv`.
 */
@Singleton
class FireTvControllerFactory internal constructor(
    credentialStore: CredentialStore,
    private val connector: AdbConnector,
    private val ioDispatcher: CoroutineDispatcher,
    private val config: FireTvConfig,
) : TvControllerFactory {

    @Inject
    constructor(credentialStore: CredentialStore) : this(
        credentialStore,
        TcpAdbConnector(
            ioDispatcher = Dispatchers.IO,
            connectTimeout = 3.seconds,
            handshakeTimeout = 5.seconds,
            commandTimeout = 15.seconds,
        ),
        Dispatchers.IO,
        FireTvConfig(),
    )

    private val keyStore = AdbKeyStore(credentialStore)

    override val protocol: TvProtocol = TvProtocol.FIRE_TV

    override fun create(device: TvDevice): FireTvController =
        FireTvController(device, keyStore, connector, config, ioDispatcher)
}
