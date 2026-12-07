package app.remoto.feature.pairing

import androidx.annotation.StringRes
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.remoto.R
import app.remoto.core.connection.NetworkMonitor
import app.remoto.core.connection.TvSessionManager
import app.remoto.core.data.TvRepository
import app.remoto.core.data.settings.SettingsRepository
import app.remoto.core.model.ConnectionState
import app.remoto.core.model.PairingMethod
import app.remoto.core.model.TvDevice
import app.remoto.core.model.TvError
import app.remoto.core.model.TvException
import app.remoto.core.model.TvProtocol
import app.remoto.core.ui.UiError
import app.remoto.core.ui.toUiError
import app.remoto.navigation.ARG_DEVICE_ID
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject

/** Where the pairing flow is. */
enum class PairingStep {
    /** Reaching the TV. */
    CONNECTING,
    /** Asking the TV to show its code. */
    REQUESTING_CODE,
    /** Waiting for the user to type [PairingUiState.code]. */
    ENTER_CODE,
    /** Waiting for the user to accept on the TV with its remote. */
    ACCEPT_ON_TV,
    /** Checking the typed code. */
    SUBMITTING,
    /** Done; a [PairingEvent.OpenRemote] follows. */
    PAIRED,
    /** Stopped on [PairingUiState.error]; offer [PairingViewModel.retry]. */
    FAILED,
}

/**
 * @property device the TV being paired, `null` while loading.
 * @property codeFormat what [code] must look like while [step] is [PairingStep.ENTER_CODE].
 * @property code sanitized user input.
 * @property error the last failure; with [PairingStep.ENTER_CODE] it is a wrong code, otherwise blocking.
 */
data class PairingUiState(
    val device: TvDevice? = null,
    val step: PairingStep = PairingStep.CONNECTING,
    val method: PairingMethod? = null,
    val codeFormat: CodeFormat? = null,
    val code: String = "",
    val error: UiError? = null,
) {
    val canSubmit: Boolean get() = step == PairingStep.ENTER_CODE && codeFormat?.isComplete(code) == true

    /** [method] once the TV told it, otherwise what the protocol normally uses (so the copy is right from the start). */
    val expectedMethod: PairingMethod get() = method ?: device?.protocol?.let(::expectedPairingMethod) ?: PairingMethod.CODE_ON_TV

    /** Instruction text for the current step, `null` on [PairingStep.FAILED] (show [error] instead). */
    @get:StringRes
    val instructionsRes: Int?
        get() = when (step) {
            PairingStep.CONNECTING, PairingStep.REQUESTING_CODE -> workingInstructionsRes(step, expectedMethod)
            PairingStep.ENTER_CODE -> when (codeFormat) {
                CodeFormat.HEX_6 -> R.string.pairing_instructions_android_tv
                CodeFormat.DIGITS_4 -> R.string.pairing_instructions_bravia_pin
                CodeFormat.PRE_SHARED_KEY, null -> R.string.pairing_instructions_psk
            }
            PairingStep.ACCEPT_ON_TV -> R.string.pairing_instructions_accept_on_tv
            PairingStep.SUBMITTING -> R.string.pairing_checking_code
            PairingStep.PAIRED -> R.string.pairing_success
            PairingStep.FAILED -> null
        }
}

/**
 * How a TV of [protocol] usually pairs, before `startPairing` says for sure: Android TV and Sony show a code,
 * Fire TV / Samsung / LG ask to accept on the TV, Roku and Sky Q need nothing.
 */
fun expectedPairingMethod(protocol: TvProtocol): PairingMethod = when (protocol) {
    TvProtocol.ANDROID_TV_REMOTE_V2, TvProtocol.SONY_BRAVIA -> PairingMethod.CODE_ON_TV
    TvProtocol.FIRE_TV, TvProtocol.SAMSUNG_TIZEN, TvProtocol.LG_WEBOS -> PairingMethod.ACCEPT_ON_TV
    TvProtocol.ROKU_ECP, TvProtocol.SKY_Q -> PairingMethod.NONE
}

/** Copy while reaching the TV: "asking for a code" only when the TV really shows one. */
@StringRes
internal fun workingInstructionsRes(step: PairingStep, method: PairingMethod): Int = when {
    method == PairingMethod.ACCEPT_ON_TV || method == PairingMethod.NONE -> R.string.pairing_connecting_to_tv
    step == PairingStep.REQUESTING_CODE && method == PairingMethod.CODE_ON_TV -> R.string.pairing_requesting_code
    else -> R.string.pairing_connecting
}

/** One-shot navigation requests from [PairingViewModel]. */
sealed interface PairingEvent {
    data class OpenRemote(val deviceId: String) : PairingEvent
}

/**
 * Pairs the TV given by the `deviceId` route argument: selects it in [TvSessionManager], asks the TV for a code
 * when the session reports [ConnectionState.PairingRequired], submits the typed code and, on success, stores the
 * MAC address (when a Bravia controller can tell), marks the TV connected and selected, then emits
 * [PairingEvent.OpenRemote]. A TV that turns out to be already paired goes straight to the remote.
 */
@HiltViewModel
class PairingViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val tvRepository: TvRepository,
    private val sessionManager: TvSessionManager,
    private val networkMonitor: NetworkMonitor,
    private val settings: SettingsRepository,
    private val macAddressFetcher: MacAddressFetcher,
) : ViewModel() {

    private val deviceId: String = checkNotNull(savedStateHandle[ARG_DEVICE_ID]) { "Missing $ARG_DEVICE_ID" }

    private val _uiState = MutableStateFlow(PairingUiState())
    val uiState: StateFlow<PairingUiState> = _uiState.asStateFlow()

    private val _events = Channel<PairingEvent>(Channel.BUFFERED)
    val events: Flow<PairingEvent> = _events.receiveAsFlow()

    private var codeRequested = false
    private var pairingJob: Job? = null
    private var paired = false

    init {
        viewModelScope.launch {
            val device = tvRepository.get(deviceId)
            if (device == null) {
                _uiState.update { it.copy(step = PairingStep.FAILED, error = UiError.PROTOCOL) }
                return@launch
            }
            _uiState.update { it.copy(device = device) }
            sessionManager.select(device)
            sessionManager.state.collect(::onConnectionState)
        }
    }

    /** Updates the code field; input is sanitized to the expected [CodeFormat]. */
    fun onCodeChange(text: String) {
        val format = _uiState.value.codeFormat ?: return
        _uiState.update { it.copy(code = format.sanitize(text), error = null) }
    }

    /** Sends the code. No-op unless [PairingUiState.canSubmit]. */
    fun submit() {
        val state = _uiState.value
        if (!state.canSubmit) return
        _uiState.update { it.copy(step = PairingStep.SUBMITTING, error = null) }
        viewModelScope.launch {
            try {
                sessionManager.finishPairing(state.code)
                onPaired()
            } catch (e: TvException) {
                if (e.error == TvError.PairingRejected) {
                    _uiState.update { it.copy(step = PairingStep.ENTER_CODE, code = "", error = UiError.PAIRING_REJECTED) }
                } else {
                    fail(e.error)
                }
            }
        }
    }

    /** Makes the TV show a fresh code (e.g. the old one expired or the TV closed its pairing window). */
    fun requestNewCode() = requestCode()

    /** Starts over after [PairingStep.FAILED]. */
    fun retry() {
        codeRequested = false
        if (sessionManager.state.value is ConnectionState.PairingRequired) {
            requestCode()
            return
        }
        _uiState.update { it.copy(step = PairingStep.CONNECTING, error = null) }
        viewModelScope.launch {
            sessionManager.connect()
            sessionManager.retryNow()
        }
    }

    private fun onConnectionState(state: ConnectionState) {
        when (state) {
            ConnectionState.Connected -> viewModelScope.launch { onPaired() }
            is ConnectionState.PairingRequired -> if (!codeRequested) requestCode()
            is ConnectionState.Failed -> if (_uiState.value.step == PairingStep.CONNECTING || _uiState.value.step == PairingStep.FAILED) {
                val error = uiErrorFor(state.error)
                _uiState.update { it.copy(step = if (state.willRetry) PairingStep.CONNECTING else PairingStep.FAILED, error = error) }
            }
            ConnectionState.Connecting, ConnectionState.Disconnected -> Unit
        }
    }

    private fun requestCode() {
        codeRequested = true
        val device = _uiState.value.device ?: return
        _uiState.update { it.copy(step = PairingStep.REQUESTING_CODE, code = "", error = null) }
        pairingJob?.cancel()
        pairingJob = viewModelScope.launch {
            try {
                when (val method = sessionManager.startPairing()) {
                    // Registered without a code (some Bravias) or already trusted (Fire TV): just reconnect;
                    // the Connected state then opens the remote.
                    PairingMethod.NONE -> {
                        _uiState.update { it.copy(step = PairingStep.CONNECTING, method = method) }
                        sessionManager.connect()
                    }
                    PairingMethod.ACCEPT_ON_TV -> {
                        _uiState.update { it.copy(step = PairingStep.ACCEPT_ON_TV, method = method) }
                        awaitAcceptOnTv()
                    }
                    PairingMethod.CODE_ON_TV, PairingMethod.PRE_SHARED_KEY -> _uiState.update {
                        it.copy(step = PairingStep.ENTER_CODE, method = method, codeFormat = CodeFormat.of(method, device.protocol))
                    }
                }
            } catch (e: TvException) {
                fail(e.error)
            }
        }
    }

    /**
     * Accept-on-TV (Fire TV / ADB): waits (up to the controller's timeout) for the user to allow the connection on
     * the TV. A denial or timeout stops on [UiError.NOT_CONFIRMED_ON_TV]; [retry] asks the TV again.
     */
    private suspend fun awaitAcceptOnTv() {
        try {
            sessionManager.finishPairing("")
            onPaired()
        } catch (e: TvException) {
            if (e.error == TvError.PairingRejected) {
                _uiState.update { it.copy(step = PairingStep.FAILED, error = UiError.NOT_CONFIRMED_ON_TV) }
            } else {
                fail(e.error)
            }
        }
    }

    private suspend fun onPaired() {
        if (paired) return
        paired = true
        _uiState.update { it.copy(step = PairingStep.PAIRED, error = null) }
        storeMacAddressIfMissing()
        tvRepository.markConnected(deviceId)
        settings.setSelectedDeviceId(deviceId)
        _events.send(PairingEvent.OpenRemote(deviceId))
    }

    private suspend fun storeMacAddressIfMissing() {
        val device = tvRepository.get(deviceId) ?: return
        if (device.macAddress != null) return
        val controller = sessionManager.controller.value ?: return
        val mac = withTimeoutOrNull(MAC_LOOKUP_TIMEOUT_MS) { macAddressFetcher.fetch(controller) } ?: return
        tvRepository.upsert(device.copy(macAddress = mac))
    }

    private fun fail(error: TvError) {
        _uiState.update { it.copy(step = PairingStep.FAILED, error = uiErrorFor(error)) }
    }

    private fun uiErrorFor(error: TvError): UiError =
        if (!networkMonitor.isOnLocalNetwork.value) UiError.NO_NETWORK else error.toUiError()

    private companion object {
        const val MAC_LOOKUP_TIMEOUT_MS = 5_000L
    }
}
