package app.remoto.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.remoto.core.data.TvRepository
import app.remoto.core.data.settings.AppSettings
import app.remoto.core.data.settings.SettingsRepository
import app.remoto.core.data.settings.ThemeSkin
import app.remoto.feature.devices.ForgetTvs
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * @property settings current preferences.
 * @property savedTvCount how many TVs "forget all" would delete (disable the action at 0).
 */
data class SettingsUiState(
    val settings: AppSettings = AppSettings(),
    val savedTvCount: Int = 0,
)

/** One-shot events from [SettingsViewModel]. */
sealed interface SettingsEvent {
    /** Every TV was forgotten: navigate to the device list, clearing the back stack. */
    data object AllTvsForgotten : SettingsEvent
}

/** Settings screen. All setters persist immediately. */
@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val settings: SettingsRepository,
    tvRepository: TvRepository,
    private val forgetTvs: ForgetTvs,
) : ViewModel() {

    val uiState: StateFlow<SettingsUiState> =
        combine(settings.settings, tvRepository.devices) { prefs, tvs -> SettingsUiState(prefs, tvs.size) }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), SettingsUiState())

    private val _events = Channel<SettingsEvent>(Channel.BUFFERED)
    val events: Flow<SettingsEvent> = _events.receiveAsFlow()

    /** 0 (off) … 100, clamped. */
    fun setHapticIntensity(value: Int) = persist { settings.setHapticIntensity(value) }

    fun setVolumeKeysControlTv(enabled: Boolean) = persist { settings.setVolumeKeysControlTv(enabled) }

    fun setLeftHandedMode(enabled: Boolean) = persist { settings.setLeftHandedMode(enabled) }

    fun setOneHandedMode(enabled: Boolean) = persist { settings.setOneHandedMode(enabled) }

    fun setRemoteNotification(enabled: Boolean) = persist { settings.setRemoteNotification(enabled) }

    fun setNotificationOnLockScreen(enabled: Boolean) = persist { settings.setNotificationOnLockScreen(enabled) }

    fun setThemeSkin(skin: ThemeSkin) = persist { settings.setThemeSkin(skin) }

    /** ARGB accent; `null` restores the theme / dynamic color. */
    fun setAccentColor(argb: Long?) = persist { settings.setAccentColor(argb) }

    /** Deletes every saved TV and its pairing secrets. */
    fun forgetAllTvs() {
        viewModelScope.launch {
            forgetTvs.forgetAll()
            _events.send(SettingsEvent.AllTvsForgotten)
        }
    }

    private fun persist(block: suspend () -> Unit) {
        viewModelScope.launch { block() }
    }

    private companion object {
        const val STOP_TIMEOUT_MS = 5_000L
    }
}
