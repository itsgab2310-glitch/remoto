package app.remoto.feature.remote

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.remoto.core.connection.NetworkMonitor
import app.remoto.core.connection.TvSessionManager
import app.remoto.core.data.TvRepository
import app.remoto.core.data.favorites.FavoritesRepository
import app.remoto.core.data.macro.MacroRepository
import app.remoto.core.data.sleep.SleepTimerState
import app.remoto.core.data.settings.AppSettings
import app.remoto.core.data.settings.SettingsRepository
import app.remoto.core.input.VolumeKeyRouter
import app.remoto.core.input.VolumeKeyTarget
import app.remoto.core.model.ConnectionState
import app.remoto.core.model.Favorite
import app.remoto.core.model.Macro
import app.remoto.core.model.MacroStep
import app.remoto.core.model.KeyAction
import app.remoto.core.model.KnownApp
import app.remoto.core.model.PowerState
import app.remoto.core.model.RemoteKey
import app.remoto.core.model.TvCapability
import app.remoto.core.model.TvProtocol
import app.remoto.core.model.TvController
import app.remoto.core.model.TvDevice
import app.remoto.core.model.TvException
import app.remoto.core.model.VolumeState
import app.remoto.core.model.supportsDigitKeys
import app.remoto.core.ui.UiError
import app.remoto.core.ui.toUiError
import app.remoto.feature.homedetect.HomeTvDetector
import app.remoto.feature.macros.MacroRunState
import app.remoto.feature.macros.MacroRunner
import app.remoto.feature.macros.applyVolume
import app.remoto.feature.sleep.SleepTimer
import app.remoto.feature.voice.VoiceCommand
import app.remoto.feature.voice.VoiceCommandParser
import app.remoto.feature.voice.VoiceFeedback
import app.remoto.navigation.ARG_DEVICE_ID
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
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
    /** Saved scenes, in the user's order (chips on the remote). */
    val macros: List<Macro> = emptyList(),
    /** The scene running now, or just finished / failed. */
    val macroRun: MacroRunState = MacroRunState.Idle,
    /** Favorites grid. */
    val favorites: List<Favorite> = emptyList(),
    /** Pending sleep timer (for any TV), `null` when none. */
    val sleepTimer: SleepTimerState? = null,
    /** Pre-filled "fade the volume" choice of the sleep timer sheet. */
    val sleepFadePreference: Boolean = true,
    /** Last touchpad mode chosen for this TV (applied only when it has [TvCapability.POINTER]). */
    val touchpadMode: TouchpadMode = TouchpadMode.ARROWS,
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

    /**
     * Whether volume/mute keys reach the TV through this device. Sky Q's remote drives the TV volume over IR/CEC,
     * so the box itself cannot change it: the remote hides the volume controls and leaves the phone keys alone.
     */
    val hasVolumeKeys: Boolean get() = device?.protocol != TvProtocol.SKY_Q

    /** Whether the numeric keypad is offered: every protocol the TV speaks is checked by [supportsDigitKeys]. */
    val hasDigitKeys: Boolean
        get() = device?.let { supportsDigitKeys(it.protocol, it.secondaryProtocols) } ?: false

    /** Touchpad toggle / hint / effective mode for the current capabilities. */
    val touchpadModeUi: TouchpadModeUi get() = touchpadModeUi(capabilities, touchpadMode)
}

/** One-shot events from [RemoteViewModel]. */
sealed interface RemoteEvent {
    /** A command failed or could not be sent: show a short snackbar/toast. */
    data class Error(val error: UiError) : RemoteEvent

    /** The TV asks for (re-)pairing: navigate to the pairing screen. Only emitted while the screen is started. */
    data class OpenPairing(val deviceId: String) : RemoteEvent

    /** The TV was deleted: navigate back to the device list. */
    data object DeviceRemoved : RemoteEvent

    /**
     * Auto-detect: this TV does not answer but [deviceId] (called [name]) does, on the current network. Navigate to
     * its remote and say so with a subtle snackbar.
     */
    data class SwitchTv(val deviceId: String, val name: String) : RemoteEvent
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
    private val macroRepository: MacroRepository,
    private val macroRunner: MacroRunner,
    private val favoritesRepository: FavoritesRepository,
    private val sleepTimer: SleepTimer,
    private val homeTvDetector: HomeTvDetector,
    private val touchpadModes: TouchpadModeMemory,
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

    private val extras: Flow<Extras> = combine(
        macroRepository.macros,
        macroRunner.state,
        favoritesRepository.favorites,
        sleepTimer.state,
        sleepTimer.fadePreference,
    ) { macros, run, favorites, timer, fade -> Extras(macros, run, favorites, timer, fade) }

    val uiState: StateFlow<RemoteUiState> = combine(
        device,
        connectionWithHistory,
        controllerDetails,
        combine(networkMonitor.isOnLocalNetwork, appSettings, touchpadModes.mode(deviceId), ::Triple),
        extras,
    ) { device, (connection, wasConnected), details, (onNetwork, prefs, touchpadMode), extras ->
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
            macros = extras.macros,
            macroRun = extras.macroRun,
            favorites = extras.favorites,
            sleepTimer = extras.sleepTimer,
            sleepFadePreference = extras.fadePreference,
            touchpadMode = touchpadMode,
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
            connection.filter { it == ConnectionState.Connected }.collect {
                tvRepository.markConnected(deviceId)
                runCatching { homeTvDetector.rememberNetwork(deviceId) }
            }
        }
        viewModelScope.launch {
            // Back on a network (maybe another one): look for the home TV again.
            networkMonitor.isOnLocalNetwork.drop(1).filter { it }.collect { if (started) detectHomeTv() }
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
        viewModelScope.launch { detectHomeTv() }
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

    /** Wakes the TV (Wake-on-LAN plus the protocol's power-on) and reconnects. */
    fun powerOn() {
        viewModelScope.launch {
            try {
                ensureSelected()
                sessionManager.powerOn()
            } catch (e: TvException) {
                emitError(e.error.toUiError())
            }
        }
    }

    /** Turns the TV off: `POWER_OFF`, falling back to the `POWER` toggle. */
    fun powerOff() = enqueue { controller ->
        try {
            controller.sendKey(RemoteKey.POWER_OFF)
        } catch (_: TvException) {
            controller.sendKey(RemoteKey.POWER)
        }
    }

    /** Presses [keys] in order, [gapMs] apart (e.g. channel digits). */
    fun keySequence(keys: List<RemoteKey>, gapMs: Long = SEQUENCE_GAP_MS) {
        if (keys.isEmpty()) return
        enqueue { controller ->
            keys.forEachIndexed { i, key ->
                if (i > 0) delay(gapMs)
                controller.sendKey(key)
            }
        }
    }

    // ---- Pointer (touchpad "Puntatore" mode) -------------------------------------------------------------------

    /** Remembers the touchpad mode for this TV (for the rest of the app session). */
    fun setTouchpadMode(mode: TouchpadMode) = touchpadModes.set(deviceId, mode)

    /**
     * Moves the TV cursor. Moves are summed while one is waiting in the command queue, so a fast drag never floods
     * the queue: the TV gets the latest total as soon as it can take it.
     */
    fun movePointer(dx: Int, dy: Int) {
        if (dx == 0 && dy == 0) return
        val first = synchronized(pointer) {
            pointer.dx += dx
            pointer.dy += dy
            (!pointer.queued).also { pointer.queued = true }
        }
        if (first) enqueue(pointerFlush) else if (connectedController() == null) emitError(notConnectedError())
    }

    /** Scrolls under the cursor (summed like [movePointer]). */
    fun scrollPointer(dx: Int, dy: Int) {
        if (dx == 0 && dy == 0) return
        val first = synchronized(pointer) {
            pointer.sx += dx
            pointer.sy += dy
            (!pointer.queued).also { pointer.queued = true }
        }
        if (first) enqueue(pointerFlush) else if (connectedController() == null) emitError(notConnectedError())
    }

    /** Clicks where the cursor is, after any pending move. */
    fun pointerClick() = enqueue { controller ->
        flushPointer(controller)
        controller.pointerClick()
    }

    private suspend fun flushPointer(controller: TvController) {
        val pending = synchronized(pointer) {
            PendingPointer(pointer.dx, pointer.dy, pointer.sx, pointer.sy).also {
                pointer.dx = 0
                pointer.dy = 0
                pointer.sx = 0
                pointer.sy = 0
                pointer.queued = false
            }
        }
        if (pending.dx != 0 || pending.dy != 0) controller.movePointer(pending.dx, pending.dy)
        if (pending.sx != 0 || pending.sy != 0) controller.scroll(pending.sx, pending.sy)
    }

    // ---- Scenes ------------------------------------------------------------------------------------------------

    /** Runs the scene [id] (cancels a scene already running). */
    fun runMacro(id: String) {
        macroRunner.runById(id)
    }

    fun cancelMacro() = macroRunner.cancel()

    // ---- Favorites ---------------------------------------------------------------------------------------------

    /** Opens the app or tunes the channel of [favorite]. */
    fun openFavorite(favorite: Favorite) = when (favorite) {
        is Favorite.App -> launchApp(favorite.app)
        is Favorite.Channel -> keySequence(favorite.keys())
    }

    fun addFavorite(favorite: Favorite) = launchIo { favoritesRepository.add(favorite) }

    fun removeFavorite(id: String) = launchIo { favoritesRepository.remove(id) }

    /** Moves the tile [id] by [offset] positions (negative = earlier). */
    fun moveFavorite(id: String, offset: Int) = launchIo { favoritesRepository.move(id, offset) }

    // ---- Sleep timer -------------------------------------------------------------------------------------------

    /** Turns this TV off in [minutes]; with [fadeVolume] the volume goes down over the last two minutes. */
    fun startSleepTimer(minutes: Int, fadeVolume: Boolean) = launchIo { sleepTimer.start(deviceId, minutes, fadeVolume) }

    fun cancelSleepTimer() = launchIo { sleepTimer.cancel() }

    // ---- Voice -------------------------------------------------------------------------------------------------

    /**
     * Acts on a recognized phrase and says what happened. Commands needing the connection report
     * [VoiceFeedback.Failed] when the TV is not connected.
     */
    fun onVoiceResult(text: String): VoiceFeedback {
        val macros = uiState.value.macros
        val command = VoiceCommandParser.parse(text, macros.map { it.name })
        val needsConnection = command !is VoiceCommand.PowerOn && command !is VoiceCommand.RunMacro && command !is VoiceCommand.Unknown
        if (needsConnection && connectedController() == null) return VoiceFeedback.Failed(notConnectedError())
        when (command) {
            is VoiceCommand.LaunchApp -> launchApp(command.app)
            is VoiceCommand.Key -> keySequence(List(command.times) { command.key }, VOICE_REPEAT_GAP_MS)
            is VoiceCommand.SetVolume -> enqueue { it.applyVolume(command.level, VOICE_REPEAT_GAP_MS) }
            VoiceCommand.PowerOn -> powerOn()
            VoiceCommand.PowerOff -> powerOff()
            is VoiceCommand.Channel -> keySequence(command.number.mapNotNull(MacroStep::digitKey))
            is VoiceCommand.Search -> enqueue { controller ->
                controller.sendKey(RemoteKey.SEARCH)
                if (TvCapability.TEXT_INPUT in controller.capabilities) {
                    delay(SEARCH_OPEN_MS)
                    controller.sendText(command.query)
                }
            }
            is VoiceCommand.RunMacro -> {
                val name = VoiceCommandParser.matchMacro(command.name, macros.map { it.name })
                val macro = macros.firstOrNull { it.name == name } ?: return VoiceFeedback.MacroNotFound(command.name)
                macroRunner.run(macro)
                return VoiceFeedback.Done(VoiceCommand.RunMacro(macro.name))
            }
            is VoiceCommand.Unknown -> return VoiceFeedback.NotUnderstood(command.text)
        }
        return VoiceFeedback.Done(command)
    }

    // ---- Auto-detect -------------------------------------------------------------------------------------------

    private suspend fun detectHomeTv() {
        if (!homeTvDetector.shouldCheck()) return
        // Give the normal connection a head start: if it works, there is nothing to detect.
        if (sessionManager.state.value == ConnectionState.Connected && sessionManager.device.value?.id == deviceId) return
        val better = runCatching { homeTvDetector.findBetterTv(deviceId) }.getOrNull() ?: return
        if (!started || connectedController() != null) return
        _events.send(RemoteEvent.SwitchTv(better.id, better.name))
    }

    override val acceptsVolumeKeys: Boolean
        get() = appSettings.value.volumeKeysControlTv && uiState.value.isConnected && uiState.value.hasVolumeKeys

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
            if (command === pointerFlush) synchronized(pointer) { pointer.reset() }
            emitError(notConnectedError())
            return
        }
        if (commands.trySend(command).isFailure && command === pointerFlush) synchronized(pointer) { pointer.reset() }
    }

    private val pointer = PointerState()
    private val pointerFlush: suspend (TvController) -> Unit = ::flushPointer

    private class PointerState {
        var dx = 0
        var dy = 0
        var sx = 0
        var sy = 0
        var queued = false

        fun reset() {
            dx = 0
            dy = 0
            sx = 0
            sy = 0
            queued = false
        }
    }

    private data class PendingPointer(val dx: Int, val dy: Int, val sx: Int, val sy: Int)

    private suspend fun execute(command: suspend (TvController) -> Unit) {
        val controller = connectedController() ?: run {
            if (command === pointerFlush) synchronized(pointer) { pointer.reset() }
            return emitError(notConnectedError())
        }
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

    private fun launchIo(block: suspend () -> Unit) {
        viewModelScope.launch { block() }
    }

    private data class Extras(
        val macros: List<Macro>,
        val macroRun: MacroRunState,
        val favorites: List<Favorite>,
        val sleepTimer: SleepTimerState?,
        val fadePreference: Boolean,
    )

    private data class ControllerDetails(
        val capabilities: Set<TvCapability> = emptySet(),
        val volume: VolumeState? = null,
        val powerState: PowerState = PowerState.UNKNOWN,
    )

    private companion object {
        const val COMMAND_BUFFER = 32
        const val ERROR_THROTTLE_MS = 2_000L
        /** Between the keys of a sequence (channel digits). */
        const val SEQUENCE_GAP_MS = 250L
        /** Between repeats of a spoken "volume up". */
        const val VOICE_REPEAT_GAP_MS = 180L
        /** Time for the TV's search screen to open before typing. */
        const val SEARCH_OPEN_MS = 1_500L
    }
}
