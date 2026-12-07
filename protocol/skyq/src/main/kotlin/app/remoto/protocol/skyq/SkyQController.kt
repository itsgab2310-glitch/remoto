package app.remoto.protocol.skyq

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
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import kotlin.time.Duration

/**
 * [TvController] for Sky Q boxes (main box and Sky Q Mini). **Unofficial**: Sky documents no LAN API; this follows
 * the community clients `dalhundal/sky-remote` and `RogerSelwyn/skyq_remote` (pyskyqremote).
 *
 * **No pairing.** [startPairing] connects and returns [PairingMethod.NONE].
 *
 * **Keys.** One TCP connection to port [DEFAULT_PORT] per key (see [SkyQRemoteSocket]): press and release are sent
 * together, so [KeyAction.DOWN] sends the whole key and [KeyAction.UP] does nothing. Keys go out strictly in call
 * order, one at a time, on a single-thread dispatcher. Volume / mute are not supported: the Sky Q remote drives the
 * TV's volume over IR / HDMI-CEC, never through the box. [RemoteKey.PLAY_PAUSE] alternates pause and play.
 *
 * **Power.** The box has a single power toggle (code 0). [RemoteKey.POWER] always toggles; [RemoteKey.POWER_ON] /
 * [RemoteKey.POWER_OFF] toggle only when the known state differs (when it is UNKNOWN they toggle best-effort).
 * The state comes from `GET :9006/as/system/information` (`activeStandby`), read at connect and every
 * `pollInterval` while connected. Boxes without that endpoint stay at [PowerState.UNKNOWN].
 *
 * **Not supported:** text input and app launch (Sky Q has Netflix, YouTube… but no known launch API).
 */
class SkyQController internal constructor(
    override val device: TvDevice,
    httpClient: OkHttpClient,
    ioDispatcher: CoroutineDispatcher,
    private val pollInterval: Duration,
    infoPort: Int,
    connectTimeoutMs: Int,
    keyTimeoutMs: Int,
) : TvController {

    override val capabilities: Set<TvCapability> = setOf(TvCapability.KEYS, TvCapability.POWER_STATE)

    private val _connectionState = MutableStateFlow<ConnectionState>(ConnectionState.Disconnected)
    override val connectionState: StateFlow<ConnectionState> = _connectionState.asStateFlow()

    override val volume: StateFlow<VolumeState?> = MutableStateFlow<VolumeState?>(null).asStateFlow()

    private val _powerState = MutableStateFlow(PowerState.UNKNOWN)
    override val powerState: StateFlow<PowerState> = _powerState.asStateFlow()

    private val remote = SkyQRemoteSocket(device.host, device.port ?: DEFAULT_PORT, connectTimeoutMs, keyTimeoutMs)
    private val api = SkyQRestApi(httpClient, device.host, infoPort, ioDispatcher)
    private val scope = CoroutineScope(SupervisorJob() + ioDispatcher)

    /** One key at a time, in order: the mutex is FIFO and the dispatcher has a single thread. */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private val keyDispatcher: CoroutineDispatcher = ioDispatcher.limitedParallelism(1)
    private val keyMutex = Mutex()

    @Volatile private var pollJob: Job? = null
    @Volatile private var systemInfo: SkyQSystemInfo? = null
    /** Whether the last play/pause command was pause (live TV starts playing). */
    @Volatile private var paused = false

    /**
     * Reachable when the remote port accepts a TCP connection or the REST API answers; the REST answer (if any) also
     * gives the power state. Fails with [TvError.Unreachable] / [TvError.Timeout] when neither works.
     */
    override suspend fun connect() {
        _connectionState.value = ConnectionState.Connecting
        try {
            coroutineScope {
                val tcp = async { runCatching { withContext(keyDispatcher) { remote.probe() } } }
                val info = async { runCatching { readSystemInfo() } }
                val tcpResult = tcp.await()
                val infoResult = info.await()
                if (tcpResult.isFailure && infoResult.isFailure) {
                    throw tcpResult.exceptionOrNull() as? TvException
                        ?: TvException(TvError.Unreachable, cause = tcpResult.exceptionOrNull())
                }
            }
            _connectionState.value = ConnectionState.Connected
            startPolling()
        } catch (e: TvException) {
            _connectionState.value = ConnectionState.Failed(e.error)
            throw e
        }
    }

    /** Sky Q needs no pairing: connects and returns [PairingMethod.NONE]. */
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
        if (action == KeyAction.UP) {
            if (key !in SkyQKeys.map) throw unsupported(key)
            return // press + release already went out with DOWN
        }
        val code = when (key) {
            RemoteKey.PLAY_PAUSE -> if (paused) SkyQCodes.PLAY else SkyQCodes.PAUSE
            RemoteKey.POWER_ON, RemoteKey.POWER_OFF -> {
                val wanted = if (key == RemoteKey.POWER_ON) PowerState.ON else PowerState.STANDBY
                if (currentPowerState() == wanted) return
                SkyQCodes.POWER
            }
            else -> SkyQKeys.map[key] ?: throw unsupported(key)
        }
        sendCode(code)
        when (key) {
            RemoteKey.PLAY_PAUSE -> paused = !paused
            RemoteKey.PLAY -> paused = false
            RemoteKey.PAUSE -> paused = true
            RemoteKey.POWER_ON -> _powerState.value = PowerState.ON
            RemoteKey.POWER_OFF -> _powerState.value = PowerState.STANDBY
            RemoteKey.POWER -> _powerState.value = when (_powerState.value) {
                PowerState.ON -> PowerState.STANDBY
                PowerState.STANDBY -> PowerState.ON
                PowerState.UNKNOWN -> PowerState.UNKNOWN
            }
            else -> Unit
        }
    }

    /** Sends a raw Sky Q command [code] (0–255, see [SkyQCodes]), e.g. [SkyQCodes.RECORD] or [SkyQCodes.BOX_OFFICE]. */
    suspend fun sendCode(code: Int) {
        require(code in 0..0xFF) { "Sky Q code out of range: $code" }
        keyMutex.withLock { withContext(keyDispatcher) { remote.send(code) } }
    }

    override suspend fun sendText(text: String) {
        throw TvException(TvError.Unsupported(TvCapability.TEXT_INPUT), "Sky Q has no network text input")
    }

    override suspend fun launchApp(app: KnownApp) {
        throw TvException(TvError.Unsupported(TvCapability.APP_LAUNCH), "Sky Q has no known app launch API")
    }

    /** Fresh `/as/system/information` (also updates [powerState]). */
    suspend fun fetchSystemInfo(): SkyQSystemInfo = readSystemInfo()

    /**
     * MAC address (`AA:BB:CC:DD:EE:FF`) from `/as/system/information`, falling back to `/as/system/deviceinformation`;
     * `null` when the box reports none. Throws [TvException] when the REST API cannot be reached.
     */
    suspend fun fetchMacAddress(): String? {
        (systemInfo ?: readSystemInfo()).macAddress?.let { return it }
        return try {
            api.deviceInformation().macAddress
        } catch (_: TvException) {
            null
        }
    }

    private suspend fun currentPowerState(): PowerState {
        if (_powerState.value != PowerState.UNKNOWN) return _powerState.value
        return try {
            readSystemInfo().powerState
        } catch (_: TvException) {
            PowerState.UNKNOWN
        }
    }

    private suspend fun readSystemInfo(): SkyQSystemInfo =
        api.systemInformation().also {
            systemInfo = it
            _powerState.value = it.powerState
        }

    /**
     * Refreshes the power state every [pollInterval]. A failed read sets UNKNOWN; after [MAX_POLL_FAILURES] in a row
     * the remote port is probed, and if that fails too the connection moves to Failed and polling stops.
     */
    private fun startPolling() {
        pollJob?.cancel()
        pollJob = scope.launch {
            var failures = 0
            while (isActive) {
                delay(pollInterval)
                try {
                    readSystemInfo()
                    failures = 0
                } catch (e: TvException) {
                    _powerState.value = PowerState.UNKNOWN
                    if (++failures >= MAX_POLL_FAILURES) {
                        failures = 0
                        try {
                            withContext(keyDispatcher) { remote.probe() }
                        } catch (probe: TvException) {
                            _connectionState.value = ConnectionState.Failed(probe.error)
                            pollJob = null
                            return@launch
                        }
                    }
                }
            }
        }
    }

    private fun unsupported(key: RemoteKey) =
        TvException(TvError.Unsupported(TvCapability.KEYS), "Sky Q has no $key key")

    companion object {
        /** Sky Q remote-control TCP port. */
        const val DEFAULT_PORT = 49160
        /** Sky Q local REST API port (`/as/system/information`). */
        const val INFO_PORT = 9006
        internal const val MAX_POLL_FAILURES = 3
    }
}
