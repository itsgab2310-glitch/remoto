package app.remoto.core.data.network

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import app.remoto.core.data.di.SettingsDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Remembers on which network each TV was last seen, as an opaque fingerprint of the Wi-Fi's subnet + gateway
 * (never the SSID, which would need the location permission). Used to prefer the TVs of the current home.
 */
@Singleton
class NetworkMemory @Inject constructor(
    @param:SettingsDataStore private val dataStore: DataStore<Preferences>,
) {
    /** TV id → network fingerprint. */
    val lastSeen: Flow<Map<String, String>> = dataStore.data
        .catch { e -> if (e is IOException) emit(emptyPreferences()) else throw e }
        .map { prefs -> decode(prefs[KEY]) }
        .distinctUntilChanged()

    suspend fun current(): Map<String, String> = lastSeen.first()

    suspend fun remember(deviceId: String, fingerprint: String) {
        dataStore.edit { prefs ->
            val map = decode(prefs[KEY])
            if (map[deviceId] != fingerprint) prefs[KEY] = encode(map + (deviceId to fingerprint))
        }
    }

    suspend fun forget(deviceId: String) {
        dataStore.edit { prefs -> prefs[KEY] = encode(decode(prefs[KEY]) - deviceId) }
    }

    private fun decode(text: String?): Map<String, String> =
        text?.let { runCatching { json.decodeFromString(serializer, it) }.getOrNull() }.orEmpty()

    private fun encode(map: Map<String, String>): String = json.encodeToString(serializer, map)

    private companion object {
        val KEY = stringPreferencesKey("tv_networks_json")
        val json = Json { ignoreUnknownKeys = true }
        val serializer = MapSerializer(String.serializer(), String.serializer())
    }
}
