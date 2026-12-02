package app.remoto.feature.macros

import app.remoto.core.connection.TvSessionManager
import app.remoto.core.data.TvRepository
import app.remoto.core.data.macro.MacroRepository
import app.remoto.core.data.settings.SettingsRepository
import app.remoto.core.model.ConnectionState
import app.remoto.core.model.Macro
import app.remoto.core.model.MacroStep
import app.remoto.core.model.PowerState
import app.remoto.core.model.RemoteKey
import app.remoto.core.model.TvCapability
import app.remoto.core.model.TvController
import app.remoto.core.model.TvDevice
import app.remoto.core.model.TvError
import app.remoto.core.model.TvException
import app.remoto.core.ui.UiError
import app.remoto.core.ui.toUiError
import app.remoto.di.ApplicationScope
import app.remoto.feature.remote.ConnectionKeepAlive
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject
import javax.inject.Singleton

/** Delays used while running a macro. */
class MacroTiming(
    /** How long a power-on step waits for the TV to come online. */
    val powerOnTimeoutMs: Long = 30_000,
    /** How long any other step waits for a connection before failing. */
    val connectTimeoutMs: Long = 15_000,
    /** Extra settle time once a woken TV is connected (it is still booting its launcher). */
    val afterPowerOnMs: Long = 1_500,
    /** Between repeated presses of one key step. */
    val keyGapMs: Long = 300,
    /** After launching an app (it needs time to open before the next key makes sense). */
    val afterAppMs: Long = 2_000,
    /** Default gap between two steps. */
    val stepGapMs: Long = 400,
    /** How often a connection wait nudges the session manager to retry right away. */
    val retryNudgeMs: Long = 3_000,
    /** How long a finished / failed state stays visible before going back to idle. */
    val resultVisibleMs: Long = 4_000,
) {
    @Inject
    constructor() : this(powerOnTimeoutMs = 30_000)
}

/** Progress of the macro being run, for the list cards and the remote's scene chips. */
sealed interface MacroRunState {
    data object Idle : MacroRunState

    /**
     * @property stepIndex 0-based index of the running step.
     * @property waitingForTv the step is waiting for the TV to wake up / connect.
     */
    data class Running(
        val macroId: String,
        val macroName: String,
        val stepIndex: Int,
        val stepCount: Int,
        val waitingForTv: Boolean = false,
    ) : MacroRunState {
        /** 0..1, counting finished steps. */
        val progress: Float get() = if (stepCount == 0) 1f else stepIndex.toFloat() / stepCount
    }

    data class Done(val macroId: String, val macroName: String) : MacroRunState

    /** [stepIndex] is -1 when the macro failed before its first step (no TV, not found). */
    data class Failed(val macroId: String, val macroName: String, val stepIndex: Int, val error: UiError) : MacroRunState

    /** The macro this state is about, `null` when idle. */
    val activeMacroId: String?
        get() = when (this) {
            Idle -> null
            is Running -> macroId
            is Done -> macroId
            is Failed -> macroId
        }
}

/** Outcome of [MacroRunner.execute]. */
sealed interface MacroResult {
    data object Success : MacroResult
    data class Failed(val stepIndex: Int, val error: UiError) : MacroResult
}

/**
 * Runs macros on [TvSessionManager]: one at a time (starting another cancels the current one), with sensible delays
 * between steps, a connection wait (≤ [MacroTiming.connectTimeoutMs]) before each TV command, and a power-on step that
 * wakes the TV (Wake-on-LAN + protocol power-on) and waits up to [MacroTiming.powerOnTimeoutMs] for it.
 *
 * Entry points for every surface (remote, scene list, voice, widget, Quick Settings tile, shortcuts, notification):
 * - [runById] / [run] — fire and forget in the application scope; observe [state];
 * - [execute] / [executeById] — suspend until done (e.g. from a `CoroutineWorker`); also updates [state];
 * - [cancel] — stops the running macro.
 *
 * The connection is held with [ConnectionKeepAlive] while running, so it works with the app closed and is released
 * (after the usual grace period) when the macro ends.
 */
@Singleton
class MacroRunner @Inject constructor(
    private val sessionManager: TvSessionManager,
    private val macros: MacroRepository,
    private val tvRepository: TvRepository,
    private val settings: SettingsRepository,
    private val keepAlive: ConnectionKeepAlive,
    @param:ApplicationScope private val scope: CoroutineScope,
    private val timing: MacroTiming,
) {
    private val _state = MutableStateFlow<MacroRunState>(MacroRunState.Idle)

    /** What is running now (or just finished / failed, for [MacroTiming.resultVisibleMs]). */
    val state: StateFlow<MacroRunState> = _state.asStateFlow()

    private var current: Job? = null

    /** Starts the macro [id] (looked up in the repository). Cancels any macro already running. */
    fun runById(id: String): Job = launchRun { executeById(id) }

    /** Starts [macro]. Cancels any macro already running. */
    fun run(macro: Macro): Job = launchRun { execute(macro) }

    /** Cancels the running macro, if any. */
    fun cancel() {
        current?.cancel()
        current = null
        _state.value = MacroRunState.Idle
    }

    /** Looks up and runs the macro [id], suspending until it ends. */
    suspend fun executeById(id: String): MacroResult {
        val macro = macros.get(id) ?: return fail(id, "", -1, UiError.MACRO_NOT_FOUND)
        return execute(macro)
    }

    /** Runs [macro], suspending until it ends. Throws [CancellationException] when cancelled. */
    suspend fun execute(macro: Macro): MacroResult {
        val device = resolveDevice(macro) ?: return fail(macro.id, macro.name, -1, UiError.NO_TV)
        // Recent scenes feed the launcher's dynamic shortcuts; never let bookkeeping stop the scene.
        try {
            settings.noteMacroRun(macro.id)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
        }
        keepAlive.acquire()
        try {
            select(device)
            macro.steps.forEachIndexed { index, step ->
                _state.value = MacroRunState.Running(macro.id, macro.name, index, macro.steps.size)
                try {
                    runStep(macro, index, device, step)
                } catch (e: StepFailure) {
                    return fail(macro.id, macro.name, index, e.error)
                } catch (e: TvException) {
                    return fail(macro.id, macro.name, index, e.error.toUiError())
                }
                if (index < macro.steps.lastIndex && step !is MacroStep.Wait) delay(gapAfter(step))
            }
            finish(MacroRunState.Done(macro.id, macro.name))
            return MacroResult.Success
        } catch (e: CancellationException) {
            if (_state.value.activeMacroId == macro.id) _state.value = MacroRunState.Idle
            throw e
        } finally {
            keepAlive.release()
        }
    }

    private fun launchRun(block: suspend () -> MacroResult): Job {
        current?.cancel()
        val job = scope.launch { block() }
        current = job
        return job
    }

    private suspend fun resolveDevice(macro: Macro): TvDevice? {
        macro.deviceId?.let { id -> tvRepository.get(id)?.let { return it } }
        sessionManager.device.value?.let { selected -> tvRepository.get(selected.id)?.let { return it } }
        settings.selectedDeviceId.first()?.let { id -> tvRepository.get(id)?.let { return it } }
        return tvRepository.devices.first().firstOrNull()
    }

    private suspend fun select(device: TvDevice) {
        if (sessionManager.device.value?.id == device.id && sessionManager.controller.value != null) {
            sessionManager.connect()
        } else {
            sessionManager.select(device)
        }
    }

    private suspend fun runStep(macro: Macro, index: Int, device: TvDevice, step: MacroStep) {
        when (step) {
            MacroStep.PowerOn -> powerOn(macro, index, device)
            MacroStep.PowerOff -> {
                val controller = connected(macro, index, device)
                try {
                    controller.sendKey(RemoteKey.POWER_OFF)
                } catch (_: TvException) {
                    // Discrete power-off not understood by this TV: the toggle works while it is on.
                    controller.sendKey(RemoteKey.POWER)
                }
            }
            is MacroStep.Key -> {
                val controller = connected(macro, index, device)
                repeat(step.repeat) { i ->
                    if (i > 0) delay(timing.keyGapMs)
                    controller.sendKey(step.key)
                }
            }
            is MacroStep.LaunchApp -> connected(macro, index, device).launchApp(step.app)
            is MacroStep.SetVolume -> connected(macro, index, device).applyVolume(step.level, timing.keyGapMs / 2)
            is MacroStep.Wait -> delay(step.ms)
            is MacroStep.Text -> {
                val controller = connected(macro, index, device)
                if (TvCapability.TEXT_INPUT !in controller.capabilities) throw StepFailure(UiError.UNSUPPORTED)
                controller.sendText(step.text)
            }
        }
    }

    private suspend fun powerOn(macro: Macro, index: Int, device: TvDevice) {
        val alreadyOn = isConnectedTo(device) && sessionManager.controller.value?.powerState?.value != PowerState.STANDBY
        if (alreadyOn) return
        try {
            sessionManager.powerOn()
        } catch (e: TvException) {
            // No MAC known and not connected yet: the TV may still be on and simply connecting. Wait for it.
            if (e.error !is TvError.Unsupported) throw e
        }
        awaitConnected(macro, index, device, timing.powerOnTimeoutMs)
        // A Bravia reachable in standby reports STANDBY: ask it to turn on now that we are connected.
        if (sessionManager.controller.value?.powerState?.value == PowerState.STANDBY) {
            runCatching { sessionManager.powerOn() }.exceptionOrNull()?.let { if (it is CancellationException) throw it }
        }
        delay(timing.afterPowerOnMs)
    }

    /** The controller once the session is connected to [device]; fails the step after the connect timeout. */
    private suspend fun connected(macro: Macro, index: Int, device: TvDevice): TvController {
        if (!isConnectedTo(device)) awaitConnected(macro, index, device, timing.connectTimeoutMs)
        return sessionManager.controller.value ?: throw StepFailure(UiError.TV_UNREACHABLE)
    }

    private fun isConnectedTo(device: TvDevice) =
        sessionManager.device.value?.id == device.id && sessionManager.state.value == ConnectionState.Connected

    private suspend fun awaitConnected(macro: Macro, index: Int, device: TvDevice, timeoutMs: Long) {
        if (isConnectedTo(device)) return
        _state.value = MacroRunState.Running(macro.id, macro.name, index, macro.steps.size, waitingForTv = true)
        // Failures are not terminal here: a TV that is booting refuses connections for a while. The session manager
        // keeps retrying; we nudge it so the backoff never makes us miss the moment the TV comes up.
        val outcome = withTimeoutOrNull(timeoutMs) {
            coroutineScope {
                val nudger = launch {
                    while (true) {
                        delay(timing.retryNudgeMs)
                        sessionManager.connect()
                        sessionManager.retryNow()
                    }
                }
                try {
                    combine(sessionManager.state, sessionManager.device) { state, selected -> state.takeIf { selected?.id == device.id } }
                        .first { it == ConnectionState.Connected || it is ConnectionState.PairingRequired }
                } finally {
                    nudger.cancel()
                }
            }
        }
        _state.value = MacroRunState.Running(macro.id, macro.name, index, macro.steps.size)
        when (outcome) {
            ConnectionState.Connected -> Unit
            is ConnectionState.PairingRequired -> throw StepFailure(UiError.PAIRING_REQUIRED)
            else -> {
                val last = sessionManager.state.value as? ConnectionState.Failed
                val error = last?.error?.takeUnless { it.isTransient }?.toUiError() ?: UiError.TV_UNREACHABLE
                throw StepFailure(error)
            }
        }
    }

    private fun gapAfter(step: MacroStep): Long = when (step) {
        is MacroStep.LaunchApp -> timing.afterAppMs
        is MacroStep.Key -> timing.keyGapMs
        else -> timing.stepGapMs
    }

    private fun fail(id: String, name: String, index: Int, error: UiError): MacroResult {
        finish(MacroRunState.Failed(id, name, index, error))
        return MacroResult.Failed(index, error)
    }

    private fun finish(state: MacroRunState) {
        _state.value = state
        scope.launch {
            delay(timing.resultVisibleMs)
            if (_state.value == state) _state.value = MacroRunState.Idle
        }
    }

    private class StepFailure(val error: UiError) : Exception(error.name)
}
