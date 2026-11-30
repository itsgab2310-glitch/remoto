package app.remoto.core.data.db

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.TypeConverters

/**
 * App database. Schemas are exported to `core/data/schemas`; bump [version] and add a `Migration`
 * (or `@AutoMigration`) whenever an entity changes.
 */
@Database(entities = [TvDeviceEntity::class], version = 1, exportSchema = true)
@TypeConverters(Converters::class)
abstract class RemotoDatabase : RoomDatabase() {
    abstract fun tvDeviceDao(): TvDeviceDao

    companion object {
        const val NAME = "remoto.db"
    }
}
