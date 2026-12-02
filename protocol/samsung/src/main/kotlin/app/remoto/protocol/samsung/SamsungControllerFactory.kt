package app.remoto.protocol.samsung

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
 * Creates [SamsungController]s for [TvProtocol.SAMSUNG_TIZEN] (secure WebSocket port
 * [SamsungController.DEFAULT_PORT]; [TvDevice.port] overrides it, REST and the legacy channel stay on
 * [SamsungController.LEGACY_PORT]). Per-TV secrets live in [CredentialStore] scope `samsung:<deviceId>`.
 * All controllers share one [OkHttpClient] (connect 3 s, read/write 5 s).
 */
@Singleton
class SamsungControllerFactory internal constructor(
    private val credentialStore: CredentialStore,
    private val httpClient: OkHttpClient,
    private val ioDispatcher: CoroutineDispatcher,
    private val config: SamsungConfig,
) : TvControllerFactory {

    @Inject
    constructor(credentialStore: CredentialStore) : this(
        credentialStore,
        OkHttpClient.Builder()
            .connectTimeout(3, TimeUnit.SECONDS)
            .readTimeout(5, TimeUnit.SECONDS)
            .writeTimeout(5, TimeUnit.SECONDS)
            .build(),
        Dispatchers.IO,
        SamsungConfig(),
    )

    override val protocol: TvProtocol = TvProtocol.SAMSUNG_TIZEN

    override fun create(device: TvDevice): SamsungController =
        SamsungController(device, credentialStore, httpClient, ioDispatcher, config)
}
