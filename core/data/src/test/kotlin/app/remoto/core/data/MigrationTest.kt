package app.remoto.core.data

import androidx.room.testing.MigrationTestHelper
import androidx.test.platform.app.InstrumentationRegistry
import app.remoto.core.data.db.ALL_MIGRATIONS
import app.remoto.core.data.db.MIGRATION_1_2
import app.remoto.core.data.db.RemotoDatabase
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Room schema migrations, validated against the exported schemas in `core/data/schemas`. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MigrationTest {

    @get:Rule
    val helper = MigrationTestHelper(InstrumentationRegistry.getInstrumentation(), RemotoDatabase::class.java)

    @Test
    fun `1 to 2 keeps saved TVs and adds an empty macros table`() {
        helper.createDatabase(DB, 1).use { db ->
            db.execSQL(
                "INSERT INTO tv_devices (id, name, host, protocol, brand, port, mac_address, model, icon_key, secondary_protocols, last_connected_at) " +
                    "VALUES ('tv-1', 'Soggiorno', '192.168.1.40', 'ANDROID_TV_REMOTE_V2', 'SONY', 6466, 'AA:BB:CC:DD:EE:FF', 'XR-55', 'living_room', 'SONY_BRAVIA', 1700000000000)",
            )
        }

        helper.runMigrationsAndValidate(DB, 2, true, MIGRATION_1_2).use { db ->
            db.query("SELECT name, host, secondary_protocols FROM tv_devices WHERE id = 'tv-1'").use { c ->
                assertThat(c.moveToFirst()).isTrue()
                assertThat(c.getString(0)).isEqualTo("Soggiorno")
                assertThat(c.getString(1)).isEqualTo("192.168.1.40")
                assertThat(c.getString(2)).isEqualTo("SONY_BRAVIA")
            }
            db.query("SELECT COUNT(*) FROM macros").use { c ->
                c.moveToFirst()
                assertThat(c.getInt(0)).isEqualTo(0)
            }
            db.execSQL(
                "INSERT INTO macros (id, name, icon_key, device_id, steps_json, position, created_at) " +
                    "VALUES ('m1', 'Serata film', 'movie', NULL, '[{\"type\":\"power_on\"}]', 0, 1)",
            )
        }
    }

    @Test
    fun `every migration is registered`() {
        assertThat(ALL_MIGRATIONS.map { it.startVersion to it.endVersion }).containsExactly(1 to 2)
    }

    private companion object {
        const val DB = "migration-test.db"
    }
}
