package app.remoto.feature.devices

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.remoto.core.data.TvRepository
import app.remoto.core.model.DiscoveredTv
import app.remoto.core.model.TvDevice
import app.remoto.discovery.TvDiscovery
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
 * @property saved saved TVs, most recently used first.
 * @property discovered TVs found on the network that are not saved yet (matched by host).
 * @property isScanning a discovery scan is running.
 * @property isLoading saved TVs not loaded yet.
 */
data class DevicesUiState(
    val saved: List<TvDevice> = emptyList(),
    val discovered: List<DiscoveredTv> = emptyList(),
    val isScanning: Boolean = false,
    val isLoading: Boolean = true,
) {
    /** Nothing saved, nothing found and no scan running: show the "add by IP" hint. */
    val isEmpty: Boolean get() = !isLoading && saved.isEmpty() && discovered.isEmpty() && !isScanning
}

/** One-shot navigation requests from [DevicesViewModel]. */
sealed interface DevicesEvent {
    data class OpenPairing(val deviceId: String) : DevicesEvent
    data class OpenRemote(val deviceId: String) : DevicesEvent
}

/**
 * Device list screen. Call [startScan] when the screen becomes visible and [stopScan] when it stops being
 * visible (e.g. from a `LifecycleStartEffect`); a scan also ends by itself after [SCAN_WINDOW_MS].
 */
@HiltViewModel
class DevicesViewModel @Inject constructor(
    private val tvRepository: TvRepository,
    private val discovery: TvDiscovery,
    private val saveDiscoveredTv: SaveDiscoveredTv,
    private val forgetTvs: ForgetTvs,
) : ViewModel() {

    private val found = MutableStateFlow<List<DiscoveredTv>>(emptyList())
    private val scanning = MutableStateFlow(false)
    private var scanJob: Job? = null
    private val _events = Channel<DevicesEvent>(Channel.BUFFERED)

    val uiState: StateFlow<DevicesUiState> = combine(tvRepository.devices, found, scanning) { saved, tvs, isScanning ->
        val savedHosts = saved.mapTo(HashSet()) { it.host }
        DevicesUiState(
            saved = saved,
            discovered = tvs.filterNot { it.host in savedHosts },
            isScanning = isScanning,
            isLoading = false,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), DevicesUiState())

    val events: Flow<DevicesEvent> = _events.receiveAsFlow()

    /** Starts scanning unless a scan is already running. Previous results stay until new ones arrive. */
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

    /** Saves a discovered TV and asks to pair with it. */
    fun saveDiscovered(tv: DiscoveredTv) {
        viewModelScope.launch { _events.send(DevicesEvent.OpenPairing(saveDiscoveredTv(tv))) }
    }

    /** Opens the remote of a saved TV. */
    fun select(deviceId: String) {
        _events.trySend(DevicesEvent.OpenRemote(deviceId))
    }

    /** Pairs a saved TV again (e.g. after a factory reset of the TV). */
    fun repair(deviceId: String) {
        _events.trySend(DevicesEvent.OpenPairing(deviceId))
    }

    /** Blank names are ignored; the name is trimmed. */
    fun rename(deviceId: String, name: String) {
        if (name.isBlank()) return
        viewModelScope.launch { tvRepository.rename(deviceId, name.trim()) }
    }

    fun setIcon(deviceId: String, icon: DeviceIcon) {
        viewModelScope.launch { tvRepository.setIcon(deviceId, icon.key) }
    }

    /** Deletes the TV and its stored pairing secrets. */
    fun delete(deviceId: String) {
        viewModelScope.launch { forgetTvs.forget(deviceId) }
    }

    companion object {
        /** A scan stops by itself after this long to spare battery and the multicast lock. */
        const val SCAN_WINDOW_MS = 30_000L
        private const val STOP_TIMEOUT_MS = 5_000L
    }
}
