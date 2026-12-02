package app.remoto.protocol.roku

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
 * Creates [RokuController]s for [TvProtocol.ROKU_ECP] (default port [RokuController.DEFAULT_PORT]).
 * All controllers share one [OkHttpClient] with short timeouts (connect 3 s, read/write 5 s).
 */
@Singleton
class RokuControllerFactory internal constructor(
    private val ioDispatcher: CoroutineDispatcher,
    private val pollInterval: Duration,
) : TvControllerFactory {

    @Inject
    constructor() : this(Dispatchers.IO, DEFAULT_POLL_INTERVAL)

    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(3, TimeUnit.SECONDS)
        .readTimeout(5, TimeUnit.SECONDS)
        .writeTimeout(5, TimeUnit.SECONDS)
        .build()

    override val protocol: TvProtocol = TvProtocol.ROKU_ECP

    override fun create(device: TvDevice): RokuController =
        RokuController(device, httpClient, ioDispatcher, pollInterval)

    companion object {
        /** How often power state is refreshed from device-info while connected (kept light: 10 s). */
        val DEFAULT_POLL_INTERVAL: Duration = 10.seconds
    }
}
