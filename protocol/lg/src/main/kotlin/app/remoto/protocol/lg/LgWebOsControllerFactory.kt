package app.remoto.protocol.lg

import app.remoto.core.model.CredentialStore
import app.remoto.core.model.TvControllerFactory
import app.remoto.core.model.TvDevice
import app.remoto.core.model.TvProtocol
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Creates [LgWebOsController]s for [TvProtocol.LG_WEBOS]. Per-device secrets (client key, pinned certificate) live in
 * [CredentialStore] under scope `lg:<deviceId>`. All controllers share one [OkHttpClient]: connect timeout 3 s,
 * no read timeout (long-lived WebSockets) but a 10 s ping so a TV that vanishes is detected.
 */
@Singleton
class LgWebOsControllerFactory internal constructor(
    private val credentialStore: CredentialStore,
    private val ioDispatcher: CoroutineDispatcher,
    private val config: LgConfig,
) : TvControllerFactory {

    @Inject
    constructor(credentialStore: CredentialStore) : this(credentialStore, Dispatchers.IO, LgConfig())

    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(3, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.SECONDS)
        .writeTimeout(5, TimeUnit.SECONDS)
        .pingInterval(10, TimeUnit.SECONDS)
        .build()

    override val protocol: TvProtocol = TvProtocol.LG_WEBOS

    override fun create(device: TvDevice): LgWebOsController =
        LgWebOsController(device, credentialStore, httpClient, ioDispatcher, config)
}
