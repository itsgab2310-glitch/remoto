package app.remoto.core.data.settings

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import app.remoto.core.data.di.SettingsDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

/** User preferences stored in a Preferences DataStore. */
@Singleton
class SettingsRepository @Inject constructor(
    @param:SettingsDataStore private val dataStore: DataStore<Preferences>,
) {
    /** All settings; emits again whenever any of them changes. */
    val settings: Flow<AppSettings> = dataStore.data
        .catch { e -> if (e is IOException) emit(emptyPreferences()) else throw e }
        .map { it.toSettings() }
        .distinctUntilChanged()

    val selectedDeviceId: Flow<String?> = field { it.selectedDeviceId }
    val hapticIntensity: Flow<Int> = field { it.hapticIntensity }
    val volumeKeysControlTv: Flow<Boolean> = field { it.volumeKeysControlTv }
    val leftHandedMode: Flow<Boolean> = field { it.leftHandedMode }
    val oneHandedMode: Flow<Boolean> = field { it.oneHandedMode }
    val themeSkin: Flow<ThemeSkin> = field { it.themeSkin }
    val accentColor: Flow<Long?> = field { it.accentColor }
    val onboardingDone: Flow<Boolean> = field { it.onboardingDone }
    val remoteNotification: Flow<Boolean> = field { it.remoteNotification }
    val notificationOnLockScreen: Flow<Boolean> = field { it.notificationOnLockScreen }
    val recentMacroIds: Flow<List<String>> = field { it.recentMacroIds }

    /** `null` clears the selection. */
    suspend fun setSelectedDeviceId(id: String?) = set(Keys.SELECTED_DEVICE, id)

    /** Clamped to [AppSettings.HAPTIC_RANGE]. */
    suspend fun setHapticIntensity(value: Int) =
        set(Keys.HAPTIC, value.coerceIn(AppSettings.HAPTIC_RANGE))

    suspend fun setVolumeKeysControlTv(enabled: Boolean) = set(Keys.VOLUME_KEYS, enabled)
    suspend fun setLeftHandedMode(enabled: Boolean) = set(Keys.LEFT_HANDED, enabled)
    suspend fun setOneHandedMode(enabled: Boolean) = set(Keys.ONE_HANDED, enabled)
    suspend fun setThemeSkin(skin: ThemeSkin) = set(Keys.THEME_SKIN, skin.name)

    /** `null` resets to the theme's default accent. */
    suspend fun setAccentColor(argb: Long?) = set(Keys.ACCENT, argb)
    suspend fun setOnboardingDone(done: Boolean) = set(Keys.ONBOARDING_DONE, done)
    suspend fun setRemoteNotification(enabled: Boolean) = set(Keys.REMOTE_NOTIFICATION, enabled)
    suspend fun setNotificationOnLockScreen(enabled: Boolean) = set(Keys.NOTIFICATION_LOCK_SCREEN, enabled)

    /** Moves [macroId] to the front of [AppSettings.recentMacroIds] (deduplicated, capped). */
    suspend fun noteMacroRun(macroId: String) {
        dataStore.edit { prefs ->
            val current = decodeIds(prefs[Keys.RECENT_MACROS])
            prefs[Keys.RECENT_MACROS] = encodeIds(listOf(macroId) + current.filterNot { it == macroId })
        }
    }

    /** Drops ids not in [existing] from the recent scenes (e.g. after deleting a scene). */
    suspend fun retainRecentMacros(existing: Set<String>) {
        dataStore.edit { prefs ->
            val current = decodeIds(prefs[Keys.RECENT_MACROS])
            val kept = current.filter { it in existing }
            if (kept != current) prefs[Keys.RECENT_MACROS] = encodeIds(kept)
        }
    }

    private fun <T> field(selector: (AppSettings) -> T): Flow<T> = settings.map(selector).distinctUntilChanged()

    private suspend fun <T> set(key: Preferences.Key<T>, value: T?) {
        dataStore.edit { prefs -> if (value == null) prefs.remove(key) else prefs[key] = value }
    }

    private fun Preferences.toSettings() = AppSettings(
        selectedDeviceId = this[Keys.SELECTED_DEVICE],
        hapticIntensity = (this[Keys.HAPTIC] ?: AppSettings.DEFAULT_HAPTIC_INTENSITY).coerceIn(AppSettings.HAPTIC_RANGE),
        volumeKeysControlTv = this[Keys.VOLUME_KEYS] ?: true,
        leftHandedMode = this[Keys.LEFT_HANDED] ?: false,
        oneHandedMode = this[Keys.ONE_HANDED] ?: false,
        themeSkin = ThemeSkin.fromName(this[Keys.THEME_SKIN]),
        accentColor = this[Keys.ACCENT],
        onboardingDone = this[Keys.ONBOARDING_DONE] ?: false,
        remoteNotification = this[Keys.REMOTE_NOTIFICATION] ?: false,
        notificationOnLockScreen = this[Keys.NOTIFICATION_LOCK_SCREEN] ?: true,
        recentMacroIds = decodeIds(this[Keys.RECENT_MACROS]),
    )

    // Ids are app-generated UUIDs (no commas); anything else is dropped on read.
    private fun decodeIds(raw: String?): List<String> =
        raw?.split(',')?.filter { it.isNotBlank() && it.length <= MAX_ID_LENGTH }?.distinct()?.take(AppSettings.MAX_RECENT_MACROS)
            ?: emptyList()

    private fun encodeIds(ids: List<String>): String =
        ids.filter { it.isNotBlank() && ',' !in it && it.length <= MAX_ID_LENGTH }.distinct().take(AppSettings.MAX_RECENT_MACROS).joinToString(",")

    private object Keys {
        val SELECTED_DEVICE = stringPreferencesKey("selected_device_id")
        val HAPTIC = intPreferencesKey("haptic_intensity")
        val VOLUME_KEYS = booleanPreferencesKey("volume_keys_control_tv")
        val LEFT_HANDED = booleanPreferencesKey("left_handed_mode")
        val ONE_HANDED = booleanPreferencesKey("one_handed_mode")
        val THEME_SKIN = stringPreferencesKey("theme_skin")
        val ACCENT = longPreferencesKey("accent_color")
        val ONBOARDING_DONE = booleanPreferencesKey("onboarding_done")
        val REMOTE_NOTIFICATION = booleanPreferencesKey("remote_notification")
        val NOTIFICATION_LOCK_SCREEN = booleanPreferencesKey("notification_lock_screen")
        val RECENT_MACROS = stringPreferencesKey("recent_macro_ids")
    }

    private companion object {
        const val MAX_ID_LENGTH = 64
    }
}
