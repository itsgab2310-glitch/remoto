package app.remoto.feature.brand

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.remoto.core.data.TvRepository
import app.remoto.core.model.DiscoveredTv
import app.remoto.discovery.TvDiscovery
import app.remoto.feature.devices.SaveDiscoveredTv
import app.remoto.navigation.ARG_BRAND
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject

/**
 * @property matching unsaved TVs speaking the chosen brand's protocols (that brand first).
 * @property others the remaining unsaved TVs, shown only after "Mostra tutte".
 */
data class ScanUiState(
    val brand: BrandChoice,
    val matching: List<DiscoveredTv> = emptyList(),
    val others: List<DiscoveredTv> = emptyList(),
    val showAll: Boolean = false,
    val isScanning: Boolean = false,
) {
    val visible: List<DiscoveredTv> get() = if (showAll) matching + others else matching
}

/** Opens pairing of a just-saved TV. */
data class ScanEvent(val deviceId: String)

/** Brand-focused discovery. Call [startScan] / [stopScan] with the screen's visibility. */
@HiltViewModel
class ScanViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    tvRepository: TvRepository,
    private val discovery: TvDiscovery,
    private val saveDiscoveredTv: SaveDiscoveredTv,
) : ViewModel() {

    val brand: BrandChoice = BrandChoice.fromKey(savedStateHandle[ARG_BRAND])

    private val found = MutableStateFlow<List<DiscoveredTv>>(emptyList())
    private val scanning = MutableStateFlow(false)
    private val showAll = MutableStateFlow(brand == BrandChoice.OTHER)
    private var scanJob: Job? = null
    private val _events = Channel<ScanEvent>(Channel.BUFFERED)
    val events: Flow<ScanEvent> = _events.receiveAsFlow()

    val uiState: StateFlow<ScanUiState> =
        combine(tvRepository.devices, found, scanning, showAll) { saved, tvs, isScanning, all ->
            val savedHosts = saved.mapTo(HashSet()) { it.host }
            val split = BrandFilter.split(brand, tvs.filterNot { it.host in savedHosts })
            ScanUiState(brand, split.matching, split.others, all, isScanning)
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), ScanUiState(brand, isScanning = true))

    fun startScan() {
        if (scanJob?.isActive == true) return
        scanJob = viewModelScope.launch {
            scanning.value = true
            try {
                withTimeoutOrNull(SCAN_WINDOW_MS) {
                    discovery.discover().filter { it.isNotEmpty() }.collect { found.value = it }
                }
            } finally {
                scanning.value = false
            }
        }
    }

    fun stopScan() {
        scanJob?.cancel()
        scanJob = null
    }

    fun showAll() {
        showAll.value = true
    }

    fun add(tv: DiscoveredTv) {
        viewModelScope.launch { _events.send(ScanEvent(saveDiscoveredTv(tv))) }
    }

    private companion object {
        const val SCAN_WINDOW_MS = 30_000L
        const val STOP_TIMEOUT_MS = 5_000L
    }
}
