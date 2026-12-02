package app.remoto.core.data.db

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/** 1 → 2: adds the `macros` table (scenes). Existing TVs are untouched. */
val MIGRATION_1_2 = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `macros` (`id` TEXT NOT NULL, `name` TEXT NOT NULL, `icon_key` TEXT NOT NULL, " +
                "`device_id` TEXT, `steps_json` TEXT NOT NULL, `position` INTEGER NOT NULL, `created_at` INTEGER NOT NULL, " +
                "PRIMARY KEY(`id`))",
        )
    }
}

/** Every migration, in order; register them all on the database builder. */
val ALL_MIGRATIONS = arrayOf(MIGRATION_1_2)
