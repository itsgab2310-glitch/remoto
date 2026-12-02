package app.remoto.protocol.roku

import app.remoto.core.model.ConnectionState
import app.remoto.core.model.KeyAction
import app.remoto.core.model.KnownApp
import app.remoto.core.model.PairingMethod
import app.remoto.core.model.PowerState
import app.remoto.core.model.RemoteKey
import app.remoto.core.model.TvCapability
import app.remoto.core.model.TvController
import app.remoto.core.model.TvDevice
import app.remoto.core.model.TvError
import app.remoto.core.model.TvException
import app.remoto.core.model.VolumeState
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.OkHttpClient
import java.text.Normalizer
import kotlin.time.Duration

/**
 * [TvController] for Roku TVs, sticks and boxes over the External Control Protocol (HTTP, port 8060).
 *
 * **No pairing.** ECP is unauthenticated: [startPairing] connects and returns [PairingMethod.NONE].
 * When the user has set *Settings → System → Advanced system settings → Control by mobile apps* to Limited,
 * the Roku answers 403 and every call fails with `TvError.Protocol(`[ECP_LIMITED]`)`; when it is Disabled,
 * port 8060 is closed and calls fail with [TvError.Unreachable].
 *
 * **Keys / text.** `POST /keypress|keydown|keyup/<Key>`; text is sent one `Lit_<char>` per code point.
 * Key and text requests are serialized so they reach the device in order.
 *
 * **State.** No volume readout (Roku only exposes volume keys). Power is read from `/query/device-info`
 * at connect and then every `pollInterval` while connected; polling stops on [disconnect] or after
 * [MAX_POLL_FAILURES] consecutive failures (the connection then moves to Failed).
 */
class RokuController internal constructor(
    override val device: TvDevice,
    httpClient: OkHttpClient,
    ioDispatcher: CoroutineDispatcher,
    private val pollInterval: Duration,
) : TvController {

    override val capabilities: Set<TvCapability> = setOf(
        TvCapability.KEYS,
        TvCapability.TEXT_INPUT,
        TvCapability.APP_LAUNCH,
        TvCapability.POWER_STATE,
    )

    private val _connectionState = MutableStateFlow<ConnectionState>(ConnectionState.Disconnected)
    override val connectionState: StateFlow<ConnectionState> = _connectionState.asStateFlow()

    override val volume: StateFlow<VolumeState?> = MutableStateFlow<VolumeState?>(null).asStateFlow()

    private val _powerState = MutableStateFlow(PowerState.UNKNOWN)
    override val powerState: StateFlow<PowerState> = _powerState.asStateFlow()

    private val api = RokuApi(httpClient, device.host, device.port ?: DEFAULT_PORT, ioDispatcher)
    private val scope = CoroutineScope(SupervisorJob() + ioDispatcher)
    private val keyMutex = Mutex()

    @Volatile private var pollJob: Job? = null
    @Volatile private var deviceInfo: RokuDeviceInfo? = null
    @Volatile private var apps: List<RokuApp>? = null

    override suspend fun connect() {
        _connectionState.value = ConnectionState.Connecting
        try {
            readDeviceInfo()
            _connectionState.value = ConnectionState.Connected
            startPolling()
        } catch (e: TvException) {
            _connectionState.value = ConnectionState.Failed(e.error)
            throw e
        }
    }

    /** Roku needs no pairing: connects and returns [PairingMethod.NONE]. */
    override suspend fun startPairing(): PairingMethod {
        connect()
        return PairingMethod.NONE
    }

    override suspend fun finishPairing(code: String) = connect()

    override suspend fun disconnect() {
        pollJob?.cancel()
        pollJob = null
        _connectionState.value = ConnectionState.Disconnected
    }

    override suspend fun sendKey(key: RemoteKey, action: KeyAction) {
        val name = RokuKeys.map[key] ?: throw TvException(TvError.Unsupported(TvCapability.KEYS), "Roku has no $key key")
        val verb = when (action) {
            KeyAction.PRESS -> "keypress"
            KeyAction.DOWN -> "keydown"
            KeyAction.UP -> "keyup"
        }
        keyMutex.withLock { api.key(verb, name) }
        if (action != KeyAction.UP) {
            when (key) {
                RemoteKey.POWER_ON -> _powerState.value = PowerState.ON
                RemoteKey.POWER_OFF -> _powerState.value = PowerState.STANDBY
                else -> Unit
            }
        }
    }

    /** Types [text] into the focused field, one `Lit_` keypress per character, in order. */
    override suspend fun sendText(text: String) {
        if (text.isEmpty()) return
        keyMutex.withLock {
            for (literal in RokuKeys.literals(text)) api.key("keypress", literal)
        }
    }

    /**
     * Launches [app]: by its well-known Roku channel id when installed, else by matching the channel title
     * in `/query/apps`. If the channel list cannot be read, the well-known id is launched blindly.
     */
    override suspend fun launchApp(app: KnownApp) {
        val knownId = CHANNEL_IDS[app]
        val list = try {
            installedApps()
        } catch (e: TvException) {
            if (knownId == null || e.error == TvError.Unreachable || e.error == TvError.Timeout) throw e
            null
        }
        val target = when (list) {
            null -> knownId
            else -> list.findMatch(app, knownId)?.id
                ?: installedApps(refresh = true).findMatch(app, knownId)?.id
        } ?: throw TvException(TvError.Protocol("${app.displayName} is not installed on the Roku"))
        api.launch(target)
    }

    /** Launches a channel by Roku id, optionally deep-linking to [contentId] (with [mediaType], e.g. `movie`). */
    suspend fun launchChannel(channelId: String, contentId: String? = null, mediaType: String? = null) =
        api.launch(channelId, contentId, mediaType)

    /** Channels installed on the device (cached after the first successful call). */
    suspend fun installedApps(refresh: Boolean = false): List<RokuApp> {
        if (!refresh) apps?.let { return it }
        return api.apps().also { apps = it }
    }

    /** Fresh `/query/device-info`. */
    suspend fun fetchDeviceInfo(): RokuDeviceInfo = readDeviceInfo()

    /** MAC address for Wake-on-LAN (`AA:BB:CC:DD:EE:FF`): the active interface's, from device-info. */
    suspend fun fetchMacAddress(): String? = (deviceInfo ?: readDeviceInfo()).macAddress

    private suspend fun readDeviceInfo(): RokuDeviceInfo =
        api.deviceInfo().also {
            deviceInfo = it
            _powerState.value = it.powerState
        }

    private fun startPolling() {
        pollJob?.cancel()
        pollJob = scope.launch {
            var failures = 0
            while (isActive) {
                delay(pollInterval)
                try {
                    readDeviceInfo()
                    failures = 0
                } catch (e: TvException) {
                    if (++failures >= MAX_POLL_FAILURES) {
                        _connectionState.value = ConnectionState.Failed(e.error)
                        _powerState.value = PowerState.UNKNOWN
                        pollJob = null
                        return@launch
                    }
                }
            }
        }
    }

    companion object {
        const val DEFAULT_PORT = 8060
        internal const val MAX_POLL_FAILURES = 3

        /** Well-known Roku channel-store ids. RaiPlay has none we rely on: it is matched by title. */
        val CHANNEL_IDS: Map<KnownApp, String> = mapOf(
            KnownApp.NETFLIX to "12",
            KnownApp.YOUTUBE to "837",
            KnownApp.PRIME_VIDEO to "13",
            KnownApp.DISNEY_PLUS to "291097",
            KnownApp.SPOTIFY to "22297",
        )

        private fun normalize(s: String): String =
            Normalizer.normalize(s, Normalizer.Form.NFD)
                .replace("+", "plus")
                .lowercase()
                .filter { it.isLetterOrDigit() }

        internal fun List<RokuApp>.findMatch(app: KnownApp, knownId: String?): RokuApp? {
            knownId?.let { id -> firstOrNull { it.id == id }?.let { return it } }
            val wanted = normalize(app.displayName)
            return firstOrNull { normalize(it.name) == wanted }
                ?: firstOrNull { normalize(it.name).startsWith(wanted) }
        }
    }
}
