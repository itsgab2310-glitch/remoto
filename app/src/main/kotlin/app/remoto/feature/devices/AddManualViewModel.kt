package app.remoto.feature.devices

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.remoto.core.model.DiscoveredTv
import app.remoto.discovery.manual.ManualTvProbe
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
import javax.inject.Inject

/** Progress of a manual IP probe. */
sealed interface ManualProbeResult {
    data object Idle : ManualProbeResult
    data object Probing : ManualProbeResult
    /** At least one TV answered at the typed address. */
    data class Found(val tvs: List<DiscoveredTv>) : ManualProbeResult
    /** Nothing answered: wrong IP, TV off, or a brand we cannot talk to. */
    data object NothingFound : ManualProbeResult
}

/**
 * @property input what the user typed.
 * @property showInvalidAddress the last [AddManualViewModel.probe] was refused because [input] is not an IPv4.
 */
data class AddManualUiState(
    val input: String = "",
    val showInvalidAddress: Boolean = false,
    val result: ManualProbeResult = ManualProbeResult.Idle,
) {
    /** Enables the "search" button. */
    val canProbe: Boolean get() = ManualTvProbe.normalizeHost(input) != null && result != ManualProbeResult.Probing
}

/** Add-by-IP screen. */
@HiltViewModel
class AddManualViewModel @Inject constructor(
    private val probe: ManualTvProbe,
    private val saveDiscoveredTv: SaveDiscoveredTv,
) : ViewModel() {

    private val _uiState = MutableStateFlow(AddManualUiState())
    val uiState: StateFlow<AddManualUiState> = _uiState.asStateFlow()

    private val _events = Channel<DevicesEvent.OpenPairing>(Channel.BUFFERED)

    /** Emits when a TV was saved and should be paired. */
    val events: Flow<DevicesEvent.OpenPairing> = _events.receiveAsFlow()

    private var probeJob: Job? = null

    fun onInputChange(text: String) {
        _uiState.update { it.copy(input = text, showInvalidAddress = false) }
    }

    /** Probes the typed address; an invalid address only sets [AddManualUiState.showInvalidAddress]. */
    fun probe() {
        val host = ManualTvProbe.normalizeHost(_uiState.value.input)
        if (host == null) {
            _uiState.update { it.copy(showInvalidAddress = true) }
            return
        }
        probeJob?.cancel()
        probeJob = viewModelScope.launch {
            _uiState.update { it.copy(input = host, result = ManualProbeResult.Probing) }
            val tvs = probe.probe(host)
            _uiState.update {
                it.copy(result = if (tvs.isEmpty()) ManualProbeResult.NothingFound else ManualProbeResult.Found(tvs))
            }
        }
    }

    /** Saves the chosen TV and asks to pair with it. */
    fun save(tv: DiscoveredTv) {
        viewModelScope.launch { _events.send(DevicesEvent.OpenPairing(saveDiscoveredTv(tv))) }
    }
}
