package app.remoto.protocol.bravia

import app.remoto.core.model.CredentialStore
import app.remoto.core.model.TvController
import app.remoto.core.model.TvControllerFactory
import app.remoto.core.model.TvDevice
import app.remoto.core.model.TvProtocol
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * Creates [BraviaController]s for [TvProtocol.SONY_BRAVIA] (default port [BraviaController.DEFAULT_PORT]).
 * All controllers share one [OkHttpClient] with short timeouts (connect 3 s, read/write 5 s).
 */
@Singleton
class BraviaControllerFactory internal constructor(
    private val credentialStore: CredentialStore,
    private val ioDispatcher: CoroutineDispatcher,
    private val pollInterval: Duration,
) : TvControllerFactory {

    @Inject
    constructor(credentialStore: CredentialStore) : this(credentialStore, Dispatchers.IO, DEFAULT_POLL_INTERVAL)

    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(3, TimeUnit.SECONDS)
        .readTimeout(5, TimeUnit.SECONDS)
        .writeTimeout(5, TimeUnit.SECONDS)
        .build()

    override val protocol: TvProtocol = TvProtocol.SONY_BRAVIA

    override fun create(device: TvDevice): BraviaController =
        BraviaController(device, credentialStore, httpClient, ioDispatcher, pollInterval)

    companion object {
        /** How often power and volume are refreshed while connected. */
        val DEFAULT_POLL_INTERVAL: Duration = 5.seconds
    }
}
