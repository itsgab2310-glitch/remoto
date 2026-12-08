package app.remoto.navigation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.remoto.core.connection.TvSessionManager
import app.remoto.core.data.TvRepository
import app.remoto.core.data.settings.SettingsRepository
import app.remoto.core.model.ConnectionState
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject

/** Resolves the start destination once at launch (see [startDestination] and [resolveStartRoute]). */
@HiltViewModel
class StartViewModel @Inject constructor(
    settings: SettingsRepository,
    tvRepository: TvRepository,
    sessionManager: TvSessionManager,
) : ViewModel() {
    private val _startRoute = MutableStateFlow<AppRoute?>(null)

    /** `null` while loading (the splash stays up); then fixed for the lifetime of the activity. */
    val startRoute: StateFlow<AppRoute?> = _startRoute.asStateFlow()

    init {
        viewModelScope.launch {
            val prefs = settings.settings.first()
            val tvs = tvRepository.devices.first()
            val route = startDestination(prefs.selectedDeviceId, tvs, prefs.onboardingDone)
            _startRoute.value = resolveStartRoute(route, tvs, sessionManager)
        }
    }
}

/** Longest the splash waits for the first connection attempt before opening the remote anyway. */
internal const val START_PROBE_TIMEOUT_MS = 1_500L

/**
 * Avoids flashing the remote of a TV that needs pairing (e.g. its secrets are gone): for a [Remote] start, selects the
 * TV, which starts the connection the remote then reuses, and waits up to [timeoutMs] for the first outcome. Pairing
 * required opens [Pairing] instead; connected, any error or the timeout keeps the remote (it handles reconnecting).
 */
internal suspend fun resolveStartRoute(
    route: AppRoute,
    saved: List<app.remoto.core.model.TvDevice>,
    sessionManager: TvSessionManager,
    timeoutMs: Long = START_PROBE_TIMEOUT_MS,
): AppRoute {
    if (route !is Remote) return route
    val device = saved.firstOrNull { it.id == route.deviceId } ?: return route
    val outcome = withTimeoutOrNull(timeoutMs) {
        sessionManager.select(device)
        sessionManager.state.first {
            it is ConnectionState.Connected || it is ConnectionState.PairingRequired || it is ConnectionState.Failed
        }
    }
    return if (outcome is ConnectionState.PairingRequired) Pairing(device.id) else route
}
