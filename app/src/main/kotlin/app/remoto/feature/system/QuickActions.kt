package app.remoto.feature.system

import app.remoto.core.connection.TvSessionManager
import app.remoto.core.data.TvRepository
import app.remoto.core.data.settings.SettingsRepository
import app.remoto.core.model.ConnectionState
import app.remoto.core.model.KnownApp
import app.remoto.core.model.PowerState
import app.remoto.core.model.RemoteKey
import app.remoto.core.model.TvController
import app.remoto.core.model.TvDevice
import app.remoto.core.model.TvError
import app.remoto.core.model.TvException
import app.remoto.core.ui.UiError
import app.remoto.core.ui.toUiError
import app.remoto.di.ApplicationScope
import app.remoto.feature.macros.MacroResult
import app.remoto.feature.macros.MacroRunner
import app.remoto.feature.remote.ConnectionKeepAlive
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject
import javax.inject.Singleton

/** A one-tap command from a system surface (widget, Quick Settings tile, notification, launcher shortcut). */
sealed interface QuickAction {
    /** Off when the TV is on and reachable, otherwise wakes it. */
    data object PowerToggle : QuickAction
    data object PowerOn : QuickAction
    data object PowerOff : QuickAction
    data object Mute : QuickAction
    data object VolumeUp : QuickAction
    data object VolumeDown : QuickAction
    data class Key(val key: RemoteKey) : QuickAction
    data class RunMacro(val id: String) : QuickAction
    data class OpenApp(val app: KnownApp) : QuickAction
}

/** Outcome of [QuickActions.perform]. */
sealed interface QuickResult {
    data object Done : QuickResult
    data class Failed(val error: UiError) : QuickResult
}

/**
 * Snapshot of the quick-action TV for system surfaces. [connection] is [ConnectionState.Disconnected] unless the
 * session is about [device]; [power] / [muted] are only known while connected (and only if the TV reports them).
 */
data class QuickStatus(
    val device: TvDevice? = null,
    val connection: ConnectionState = ConnectionState.Disconnected,
    val power: PowerState = PowerState.UNKNOWN,
    val muted: Boolean? = null,
) {
    val isConnected: Boolean get() = connection == ConnectionState.Connected
}

/**
 * The TV system surfaces act on: the selected TV if still saved, else the one the session is on, else the most
 * recently connected saved TV (never-connected TVs last).
 */
fun pickTarget(selectedId: String?, sessionDeviceId: String?, saved: List<TvDevice>): TvDevice? =
    saved.firstOrNull { it.id == selectedId }
        ?: saved.firstOrNull { it.id == sessionDeviceId }
        ?: saved.maxWithOrNull(compareBy<TvDevice> { it.lastConnectedAt ?: Long.MIN_VALUE })

/** Timeouts of [QuickActions]. */
class QuickActionTiming(
    /** How long a command waits for the connection before giving up. */
    val connectTimeoutMs: Long = 8_000,
    /** Power toggle: how long to look for a running TV before deciding it is off and waking it. */
    val toggleProbeMs: Long = 3_000,
    /** The connection opened for a quick action is closed after this idle time (unless the app holds it). */
    val idleDisconnectMs: Long = 20_000,
) {
    @Inject
    constructor() : this(connectTimeoutMs = 8_000)
}

/**
 * The single entry point every system surface uses to command the TV, so they all behave the same way.
 *
 * It picks the TV (the selected one, else the most recently connected saved TV), connects on demand through
 * [TvSessionManager] (≤ [QuickActionTiming.connectTimeoutMs]), sends the command and keeps the connection for
 * [QuickActionTiming.idleDisconnectMs] so a burst of taps (volume +, +, +) reuses it; then it disconnects to save
 * battery, unless the app UI (or a running scene) still holds it through [ConnectionKeepAlive].
 *
 * Commands are serialized (taps run in order) and run in the application scope, so a caller that goes away (a
 * broadcast receiver finishing, a tile unbinding) does not cut a command in half. It never throws (except
 * cancellation of the caller): every failure is a [QuickResult.Failed] with a [UiError].
 */
@Singleton
class QuickActions @Inject constructor(
    private val sessionManager: TvSessionManager,
    private val tvRepository: TvRepository,
    private val settings: SettingsRepository,
    private val keepAlive: ConnectionKeepAlive,
    private val macroRunner: MacroRunner,
    @param:ApplicationScope private val scope: CoroutineScope,
    private val timing: QuickActionTiming,
) {
    private val mutex = Mutex()

    /** Runs [action] and suspends until it is done. */
    suspend fun perform(action: QuickAction): QuickResult = scope.async { guarded(action) }.await()

    /** Fire-and-forget variant of [perform]; [onResult] is called on the application scope's dispatcher. */
    fun dispatch(action: QuickAction, onResult: (QuickResult) -> Unit = {}): Job =
        scope.launch { onResult(guarded(action)) }

    // Scenes have their own one-at-a-time runner and can take long: they do not hold up single commands.
    private suspend fun guarded(action: QuickAction): QuickResult =
        if (action is QuickAction.RunMacro) execute(action) else mutex.withLock { execute(action) }

    /** The TV quick actions talk to (see [pickTarget]); `null` when none is saved. */
    val target: Flow<TvDevice?> =
        combine(settings.selectedDeviceId, sessionManager.device, tvRepository.devices) { selected, current, saved ->
            pickTarget(selected, current?.id, saved)
        }.distinctUntilChanged()

    /** What the tiles, the widget and the notification show about [target]. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val status: Flow<QuickStatus> = combine(target, sessionManager.device, sessionManager.state, sessionManager.controller) { device, current, state, controller ->
        Triple(device, state.takeIf { device != null && current?.id == device.id } ?: ConnectionState.Disconnected, controller.takeIf { device != null && current?.id == device.id })
    }.flatMapLatest { (device, state, controller) ->
        if (controller == null || state != ConnectionState.Connected) {
            flowOf(QuickStatus(device, state, PowerState.UNKNOWN, null))
        } else {
            combine(controller.powerState, controller.volume) { power, volume -> QuickStatus(device, state, power, volume?.muted) }
        }
    }.distinctUntilChanged()

    /** The TV quick actions talk to right now, or `null` when none is saved. */
    suspend fun targetDevice(): TvDevice? = target.first()

    private suspend fun execute(action: QuickAction): QuickResult {
        if (action is QuickAction.RunMacro) {
            return try {
                when (val result = macroRunner.executeById(action.id)) {
                    MacroResult.Success -> QuickResult.Done
                    is MacroResult.Failed -> QuickResult.Failed(result.error)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                QuickResult.Failed(UiError.PROTOCOL)
            }
        }
        val device = try {
            targetDevice()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        } ?: return QuickResult.Failed(UiError.NO_TV)
        keepAlive.acquire()
        return try {
            ensureSelected(device)
            run(action, device)
            QuickResult.Done
        } catch (e: Failure) {
            QuickResult.Failed(e.error)
        } catch (e: TvException) {
            QuickResult.Failed(e.error.toUiError())
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            QuickResult.Failed(UiError.PROTOCOL)
        } finally {
            keepAlive.release(timing.idleDisconnectMs)
        }
    }

    private suspend fun run(action: QuickAction, device: TvDevice) {
        when (action) {
            QuickAction.PowerToggle -> powerToggle(device)
            QuickAction.PowerOn -> powerOn(device)
            QuickAction.PowerOff -> connected(device).powerOff()
            QuickAction.Mute -> connected(device).sendKey(RemoteKey.MUTE)
            QuickAction.VolumeUp -> connected(device).sendKey(RemoteKey.VOLUME_UP)
            QuickAction.VolumeDown -> connected(device).sendKey(RemoteKey.VOLUME_DOWN)
            is QuickAction.Key -> connected(device).sendKey(action.key)
            is QuickAction.OpenApp -> connected(device).launchApp(action.app)
            is QuickAction.RunMacro -> error("handled by execute")
        }
    }

    private suspend fun powerToggle(device: TvDevice) {
        // A TV that answers and is not in standby is on: switch it off. Otherwise (no answer, standby) wake it.
        val controller = awaitConnected(device, timing.toggleProbeMs, failOnTimeout = false)
        if (controller != null && controller.powerState.value != PowerState.STANDBY) {
            controller.sendKey(RemoteKey.POWER)
        } else {
            powerOn(device)
        }
    }

    private suspend fun powerOn(device: TvDevice) {
        try {
            // Wake-on-LAN when the MAC is known, plus the protocol's power-on when connected.
            sessionManager.powerOn()
            return
        } catch (e: TvException) {
            if (e.error !is TvError.Unsupported) throw e
        }
        // No MAC and not connected yet: the TV may be in network standby and simply still connecting.
        connected(device)
        sessionManager.powerOn()
    }

    private suspend fun TvController.powerOff() {
        try {
            sendKey(RemoteKey.POWER_OFF)
        } catch (_: TvException) {
            sendKey(RemoteKey.POWER)
        }
    }

    private suspend fun ensureSelected(device: TvDevice) {
        if (sessionManager.device.value?.id == device.id && sessionManager.controller.value != null) {
            sessionManager.connect()
        } else {
            sessionManager.select(device)
        }
    }

    private suspend fun connected(device: TvDevice): TvController =
        awaitConnected(device, timing.connectTimeoutMs, failOnTimeout = true)!!

    /**
     * The controller once connected to [device]. Pairing needed or a permanent failure end the wait early. On
     * timeout: a [Failure] when [failOnTimeout], else `null`.
     */
    private suspend fun awaitConnected(device: TvDevice, timeoutMs: Long, failOnTimeout: Boolean): TvController? {
        if (!isConnectedTo(device)) sessionManager.retryNow() // skip any backoff wait left from earlier attempts
        val outcome = withTimeoutOrNull(timeoutMs) {
            combine(sessionManager.state, sessionManager.device) { state, selected -> state.takeIf { selected?.id == device.id } }
                .first { state ->
                    state == ConnectionState.Connected ||
                        state is ConnectionState.PairingRequired ||
                        (state is ConnectionState.Failed && !state.willRetry)
                }
        }
        return when (outcome) {
            ConnectionState.Connected -> sessionManager.controller.value ?: throw Failure(UiError.TV_UNREACHABLE)
            is ConnectionState.PairingRequired -> throw Failure(UiError.PAIRING_REQUIRED)
            is ConnectionState.Failed -> throw Failure(outcome.error.toUiError())
            else -> if (failOnTimeout) throw Failure(UiError.TV_UNREACHABLE) else null
        }
    }

    private fun isConnectedTo(device: TvDevice) =
        sessionManager.device.value?.id == device.id && sessionManager.state.value == ConnectionState.Connected

    private class Failure(val error: UiError) : Exception(error.name)
}
