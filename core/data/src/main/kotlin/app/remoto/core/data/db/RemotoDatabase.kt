package app.remoto.core.data.db

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.TypeConverters

/**
 * App database. Schemas are exported to `core/data/schemas`; bump [version] and add a `Migration`
 * (or `@AutoMigration`) whenever an entity changes, and list it in [ALL_MIGRATIONS].
 *
 * - v1: `tv_devices`.
 * - v2: `macros` ([MIGRATION_1_2]).
 */
@Database(entities = [TvDeviceEntity::class, MacroEntity::class], version = 2, exportSchema = true)
@TypeConverters(Converters::class)
abstract class RemotoDatabase : RoomDatabase() {
    abstract fun tvDeviceDao(): TvDeviceDao

    abstract fun macroDao(): MacroDao

    companion object {
        const val NAME = "remoto.db"
    }
}
