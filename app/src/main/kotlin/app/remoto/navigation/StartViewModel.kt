package app.remoto.navigation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.remoto.core.data.TvRepository
import app.remoto.core.data.settings.SettingsRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.take
import javax.inject.Inject

/** Resolves the start destination once at launch (see [startDestination]). */
@HiltViewModel
class StartViewModel @Inject constructor(
    settings: SettingsRepository,
    tvRepository: TvRepository,
) : ViewModel() {
    /** `null` while loading; then fixed for the lifetime of the activity. */
    val startRoute: StateFlow<AppRoute?> =
        combine(settings.settings, tvRepository.devices) { prefs, tvs -> startDestination(prefs.selectedDeviceId, tvs, prefs.onboardingDone) }
            .take(1)
            .stateIn(viewModelScope, SharingStarted.Eagerly, null)
}
