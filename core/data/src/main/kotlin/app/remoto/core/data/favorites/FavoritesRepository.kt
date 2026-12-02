package app.remoto.core.data.favorites

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import app.remoto.core.data.di.SettingsDataStore
import app.remoto.core.data.json.RemotoJson
import app.remoto.core.model.Favorite
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Favorites grid of the remote (apps and channels), in the user's order. Stored as one JSON array in the settings
 * DataStore: a handful of small items, always read and rewritten together.
 */
@Singleton
class FavoritesRepository @Inject constructor(
    @param:SettingsDataStore private val dataStore: DataStore<Preferences>,
) {
    val favorites: Flow<List<Favorite>> = dataStore.data
        .catch { e -> if (e is IOException) emit(emptyPreferences()) else throw e }
        .map { prefs -> prefs[KEY]?.let(RemotoJson::decodeFavorites).orEmpty() }
        .distinctUntilChanged()

    suspend fun current(): List<Favorite> = favorites.first()

    /** Appends [favorite] (ignored when its id exists or the grid is full). */
    suspend fun add(favorite: Favorite) = edit { list ->
        if (list.any { it.id == favorite.id } || list.size >= Favorite.MAX_FAVORITES) list else list + favorite
    }

    suspend fun remove(id: String) = edit { list -> list.filterNot { it.id == id } }

    /** Moves the tile [id] by [offset] positions (clamped to the grid). */
    suspend fun move(id: String, offset: Int) = edit { list ->
        val from = list.indexOfFirst { it.id == id }
        if (from < 0) return@edit list
        val to = (from + offset).coerceIn(0, list.lastIndex)
        list.toMutableList().apply { add(to, removeAt(from)) }
    }

    /** Replaces the whole grid (backup restore, or a full reorder). */
    suspend fun replaceAll(favorites: List<Favorite>) = edit { favorites.distinctBy { it.id }.take(Favorite.MAX_FAVORITES) }

    private suspend fun edit(transform: (List<Favorite>) -> List<Favorite>) {
        dataStore.edit { prefs ->
            val current = prefs[KEY]?.let(RemotoJson::decodeFavorites).orEmpty()
            prefs[KEY] = RemotoJson.encodeFavorites(transform(current))
        }
    }

    private companion object {
        val KEY = stringPreferencesKey("favorites_json")
    }
}
