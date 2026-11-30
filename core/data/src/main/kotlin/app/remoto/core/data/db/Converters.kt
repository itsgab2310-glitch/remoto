package app.remoto.core.data.db

import androidx.room.TypeConverter
import app.remoto.core.model.TvProtocol

/** Stores protocol lists as comma-separated enum names; unknown names (from newer app versions) are dropped. */
class Converters {
    @TypeConverter
    fun protocolsToString(value: List<TvProtocol>): String = value.joinToString(",") { it.name }

    @TypeConverter
    fun stringToProtocols(value: String): List<TvProtocol> =
        value.split(',').mapNotNull { name -> TvProtocol.entries.firstOrNull { it.name == name.trim() } }
}
