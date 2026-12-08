package app.remoto.protocol.skyq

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
 * Creates [SkyQController]s for [TvProtocol.SKY_Q] (default port [SkyQController.DEFAULT_PORT]).
 * Key connections: connect timeout 2 s, whole exchange ≤ 3 s. REST state calls share one [OkHttpClient]
 * (connect 2 s, read 3 s).
 */
@Singleton
class SkyQControllerFactory internal constructor(
    private val ioDispatcher: CoroutineDispatcher,
    private val pollInterval: Duration,
    private val infoPort: Int,
    private val connectTimeoutMs: Int,
    private val keyTimeoutMs: Int,
) : TvControllerFactory {

    @Inject
    constructor() : this(Dispatchers.IO, DEFAULT_POLL_INTERVAL, SkyQController.INFO_PORT, CONNECT_TIMEOUT_MS, KEY_TIMEOUT_MS)

    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(connectTimeoutMs.toLong(), TimeUnit.MILLISECONDS)
        .readTimeout(3, TimeUnit.SECONDS)
        .writeTimeout(3, TimeUnit.SECONDS)
        .callTimeout(4, TimeUnit.SECONDS)
        .build()

    override val protocol: TvProtocol = TvProtocol.SKY_Q

    override fun create(device: TvDevice): SkyQController =
        SkyQController(device, httpClient, ioDispatcher, pollInterval, infoPort, connectTimeoutMs, keyTimeoutMs)

    companion object {
        /** How often power state is refreshed while connected (kept light: 10 s). */
        val DEFAULT_POLL_INTERVAL: Duration = 10.seconds
        const val CONNECT_TIMEOUT_MS = 2_000
        const val KEY_TIMEOUT_MS = 3_000
    }
}
