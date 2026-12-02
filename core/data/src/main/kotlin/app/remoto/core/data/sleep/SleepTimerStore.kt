package app.remoto.core.data.sleep

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import app.remoto.core.data.di.SettingsDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

/** A scheduled sleep timer: turn [deviceId] off at [endsAt] (epoch millis). */
data class SleepTimerState(val deviceId: String, val endsAt: Long, val fadeVolume: Boolean)

/** Persists the pending sleep timer so the UI can show it after the app restarts. */
@Singleton
class SleepTimerStore @Inject constructor(
    @param:SettingsDataStore private val dataStore: DataStore<Preferences>,
) {
    val state: Flow<SleepTimerState?> = dataStore.data
        .catch { e -> if (e is IOException) emit(emptyPreferences()) else throw e }
        .map { prefs ->
            val device = prefs[DEVICE]
            val end = prefs[ENDS_AT]
            if (device != null && end != null) SleepTimerState(device, end, prefs[FADE] ?: true) else null
        }
        .distinctUntilChanged()

    /** Remembered "fade the volume" choice, `true` by default. */
    val fadePreference: Flow<Boolean> = dataStore.data
        .catch { e -> if (e is IOException) emit(emptyPreferences()) else throw e }
        .map { it[FADE_PREF] ?: true }
        .distinctUntilChanged()

    suspend fun current(): SleepTimerState? = state.first()

    suspend fun set(timer: SleepTimerState) {
        dataStore.edit {
            it[DEVICE] = timer.deviceId
            it[ENDS_AT] = timer.endsAt
            it[FADE] = timer.fadeVolume
            it[FADE_PREF] = timer.fadeVolume
        }
    }

    /** Clears the timer; with [onlyIfEndsAt] only when it is still that timer (a newer one is kept). */
    suspend fun clear(onlyIfEndsAt: Long? = null) {
        dataStore.edit {
            if (onlyIfEndsAt != null && it[ENDS_AT] != onlyIfEndsAt) return@edit
            it.remove(DEVICE)
            it.remove(ENDS_AT)
            it.remove(FADE)
        }
    }

    private companion object {
        val DEVICE = stringPreferencesKey("sleep_device_id")
        val ENDS_AT = longPreferencesKey("sleep_ends_at")
        val FADE = booleanPreferencesKey("sleep_fade")
        val FADE_PREF = booleanPreferencesKey("sleep_fade_pref")
    }
}
