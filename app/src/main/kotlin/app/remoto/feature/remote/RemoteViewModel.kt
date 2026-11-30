package app.remoto.feature.remote

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.remoto.core.connection.NetworkMonitor
import app.remoto.core.connection.TvSessionManager
import app.remoto.core.data.TvRepository
import app.remoto.core.data.settings.AppSettings
import app.remoto.core.data.settings.SettingsRepository
import app.remoto.core.input.VolumeKeyRouter
import app.remoto.core.input.VolumeKeyTarget
import app.remoto.core.model.ConnectionState
import app.remoto.core.model.KeyAction
import app.remoto.core.model.KnownApp
import app.remoto.core.model.PowerState
import app.remoto.core.model.RemoteKey
import app.remoto.core.model.TvCapability
import app.remoto.core.model.TvController
import app.remoto.core.model.TvDevice
import app.remoto.core.model.TvException
import app.remoto.core.model.VolumeState
import app.remoto.core.ui.UiError
import app.remoto.core.ui.toUiError
import app.remoto.navigation.ARG_DEVICE_ID
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.runningFold
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/**
 * Everything the remote screen draws.
 *
 * @property device the TV, `null` while loading.
 * @property connection connection state of this TV ([ConnectionState.Disconnected] while another TV is selected).
 * @property capabilities what the TV supports right now; hide controls that are missing.
 * @property volume current volume when the TV reports it.
 * @property connectionUi coarse status for the status dot / chip (stable enum, good for animating transitions).
 * @property isOnLocalNetwork the phone is on Wi-Fi / Ethernet.
 */
data class RemoteUiState(
    val device: TvDevice? = null,
    val connection: ConnectionState = ConnectionState.Disconnected,
    val connectionUi: ConnectionUi = ConnectionUi.OFFLINE,
    val capabilities: Set<TvCapability> = emptySet(),
    val volume: VolumeState? = null,
    val powerState: PowerState = PowerState.UNKNOWN,
    val isOnLocalNetwork: Boolean = true,
    val leftHandedMode: Boolean = false,
    val oneHandedMode: Boolean = false,
) {
    val isConnected: Boolean get() = connection == ConnectionState.Connected

    /** Connecting for the first time or silently reconnecting. */
    val isConnecting: Boolean
        get() = connection == ConnectionState.Connecting || (connection as? ConnectionState.Failed)?.willRetry == true

    /** Why the remote is not usable, `null` while connected or connecting cleanly. */
    val error: UiError?
        get() = when {
            isConnected -> null
            !isOnLocalNetwork -> UiError.NO_NETWORK
            connection is ConnectionState.Failed -> connection.error.toUiError()
            connection is ConnectionState.PairingRequired -> UiError.PAIRING_REQUIRED
            else -> null
        }

    fun supports(capability: TvCapability): Boolean = capability in capabilities
}

/** One-shot events from [RemoteViewModel]. */
sealed interface RemoteEvent {
    /** A command failed or could not be sent: show a short snackbar/toast. */
    data class Error(val error: UiError) : RemoteEvent

    /** The TV asks for (re-)pairing: navigate to the pairing screen. Only emitted while the screen is started. */
    data class OpenPairing(val deviceId: String) : RemoteEvent

    /** The TV was deleted: navigate back to the device list. */
    data object DeviceRemoved : RemoteEvent
}

/**
 * Remote control for the TV given by the `deviceId` route argument.
 *
 * The screen must call [onStart] / [onStop] from its lifecycle (e.g. `LifecycleStartEffect`): while started the
 * TV is selected and kept connected, and the phone's volume keys are routed to it (when enabled in settings);
 * after the screen stops the connection is closed once [ConnectionKeepAlive.GRACE_PERIOD_MS] have passed.
 *
 * Commands never throw: failures, and commands attempted while not connected (nothing is queued), are reported
 * as [RemoteEvent.Error]. Commands run one at a time, in order.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class RemoteViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val tvRepository: TvRepository,
    private val sessionManager: TvSessionManager,
    private val networkMonitor: NetworkMonitor,
    private val settings: SettingsRepository,
    private val keepAlive: ConnectionKeepAlive,
    private val volumeKeyRouter: VolumeKeyRouter,
) : ViewModel(), VolumeKeyTarget {

    /** The TV this remote controls. */
    val deviceId: String = checkNotNull(savedStateHandle[ARG_DEVICE_ID]) { "Missing $ARG_DEVICE_ID" }

    private val appSettings = settings.settings.stateIn(viewModelScope, SharingStarted.Eagerly, AppSettings())

    private val device = tvRepository.observe(deviceId).stateIn(viewModelScope, SharingStarted.Eagerly, null)

    private val connection: Flow<ConnectionState> =
        combine(sessionManager.state, sessionManager.device) { state, selected ->
            if (selected?.id == deviceId) state else ConnectionState.Disconnected
        }.distinctUntilChanged()

    /** Pairs each state with "connected at least once since the last intentional disconnect / pairing". */
    private val connectionWithHistory: Flow<Pair<ConnectionState, Boolean>> =
        connection.runningFold(ConnectionState.Disconnected as ConnectionState to false) { (_, was), state ->
            state to when (state) {
                ConnectionState.Connected -> true
                ConnectionState.Disconnected, is ConnectionState.PairingRequired -> false
                else -> was
            }
        }

    private val controllerDetails: Flow<ControllerDetails> =
        combine(sessionManager.controller, sessionManager.device) { controller, selected ->
            controller?.takeIf { selected?.id == deviceId }
        }.flatMapLatest { controller ->
            if (controller == null) {
                flowOf(ControllerDetails())
            } else {
                // Capabilities of a composite change with the connection of its parts: re-read on every state change.
                combine(controller.volume, controller.powerState, sessionManager.state) { volume, power, _ ->
                    ControllerDetails(controller.capabilities, volume, power)
                }
            }
        }

    val uiState: StateFlow<RemoteUiState> = combine(
        device,
        connectionWithHistory,
        controllerDetails,
        networkMonitor.isOnLocalNetwork,
        appSettings,
    ) { device, (connection, wasConnected), details, onNetwork, prefs ->
        RemoteUiState(
            device = device,
            connection = connection,
            connectionUi = connectionUi(connection, onNetwork, wasConnected),
            capabilities = details.capabilities,
            volume = details.volume,
            powerState = details.powerState,
            isOnLocalNetwork = onNetwork,
            leftHandedMode = prefs.leftHandedMode,
            oneHandedMode = prefs.oneHandedMode,
        )
    }.stateIn(viewModelScope, SharingStarted.Eagerly, RemoteUiState())

    private val _events = Channel<RemoteEvent>(Channel.BUFFERED)
    val events: Flow<RemoteEvent> = _events.receiveAsFlow()

    private val commands = Channel<suspend (TvController) -> Unit>(COMMAND_BUFFER, BufferOverflow.DROP_LATEST)
    private var started = false
    private var lastError: Pair<UiError, TimeMark>? = null

    init {
        viewModelScope.launch { settings.setSelectedDeviceId(deviceId) }
        viewModelScope.launch { for (command in commands) execute(command) }
        viewModelScope.launch {
            connection.filter { it == ConnectionState.Connected }.collect { tvRepository.markConnected(deviceId) }
        }
        viewModelScope.launch {
            connection.filterIsInstance<ConnectionState.PairingRequired>().collect {
                if (started) _events.send(RemoteEvent.OpenPairing(deviceId))
            }
        }
        viewModelScope.launch {
            // Missing from the start, or deleted later: leave. Renames / a learned MAC refresh the session.
            tvRepository.observe(deviceId).distinctUntilChanged().collect { current ->
                if (current == null) {
                    _events.send(RemoteEvent.DeviceRemoved)
                    return@collect
                }
                if (started) {
                    sessionManager.select(current)
                }
            }
        }
    }

    /** The screen became visible: connect and take the volume keys. */
    fun onStart() {
        if (started) return
        started = true
        keepAlive.acquire()
        volumeKeyRouter.register(this)
        viewModelScope.launch {
            ensureSelected()
            val state = sessionManager.state.value
            if (state is ConnectionState.PairingRequired) _events.send(RemoteEvent.OpenPairing(deviceId))
        }
    }

    /** The screen is no longer visible: release the volume keys; the connection closes after a grace period. */
    fun onStop() {
        if (!started) return
        started = false
        volumeKeyRouter.unregister(this)
        keepAlive.release()
    }

    /** Sends [key]. Use [KeyAction.PRESS] for taps and for each repeat of a held button. */
    fun key(key: RemoteKey, action: KeyAction = KeyAction.PRESS) = enqueue { it.sendKey(key, action) }

    /** Types [text] into the focused field on the TV. Empty text is ignored. */
    fun sendText(text: String) {
        if (text.isNotEmpty()) enqueue { it.sendText(text) }
    }

    fun launchApp(app: KnownApp) = enqueue { it.launchApp(app) }

    /** Sets an absolute volume (needs [TvCapability.VOLUME_SET]). */
    fun setVolume(level: Int) = enqueue { it.setVolume(level) }

    /**
     * Turns the TV off when it is on, otherwise wakes it (Wake-on-LAN plus the protocol's power-on) and reconnects.
     */
    fun powerToggle() {
        val state = uiState.value
        if (state.isConnected && state.powerState != PowerState.STANDBY) {
            enqueue { it.sendKey(RemoteKey.POWER) }
            return
        }
        viewModelScope.launch {
            try {
                ensureSelected()
                sessionManager.powerOn()
            } catch (e: TvException) {
                emitError(e.error.toUiError())
            }
        }
    }

    /** Retries the connection right away (e.g. from an error banner). */
    fun retry() {
        viewModelScope.launch {
            ensureSelected()
            sessionManager.connect()
            sessionManager.retryNow()
        }
    }

    override val acceptsVolumeKeys: Boolean
        get() = appSettings.value.volumeKeysControlTv && uiState.value.isConnected

    override fun onVolumeKey(key: RemoteKey) = key(key)

    override fun onCleared() {
        onStop()
    }

    private suspend fun ensureSelected() {
        if (sessionManager.device.value?.id == deviceId && sessionManager.controller.value != null) {
            sessionManager.connect()
            return
        }
        val current = tvRepository.get(deviceId) ?: return
        sessionManager.select(current)
    }

    private fun enqueue(command: suspend (TvController) -> Unit) {
        if (connectedController() == null) {
            emitError(notConnectedError())
            return
        }
        commands.trySend(command)
    }

    private suspend fun execute(command: suspend (TvController) -> Unit) {
        val controller = connectedController() ?: return emitError(notConnectedError())
        try {
            command(controller)
        } catch (e: TvException) {
            emitError(e.error.toUiError())
        }
    }

    private fun connectedController(): TvController? =
        sessionManager.controller.value?.takeIf {
            sessionManager.device.value?.id == deviceId && sessionManager.state.value == ConnectionState.Connected
        }

    private fun notConnectedError(): UiError = uiState.value.error ?: UiError.TV_UNREACHABLE

    /** Drops repeats of the same error within [ERROR_THROTTLE_MS] (e.g. while a button is held). */
    private fun emitError(error: UiError) {
        val previous = lastError
        if (previous != null && previous.first == error && previous.second.elapsedNow().inWholeMilliseconds < ERROR_THROTTLE_MS) return
        lastError = error to TimeSource.Monotonic.markNow()
        _events.trySend(RemoteEvent.Error(error))
    }

    private data class ControllerDetails(
        val capabilities: Set<TvCapability> = emptySet(),
        val volume: VolumeState? = null,
        val powerState: PowerState = PowerState.UNKNOWN,
    )

    private companion object {
        const val COMMAND_BUFFER = 32
        const val ERROR_THROTTLE_MS = 2_000L
    }
}
