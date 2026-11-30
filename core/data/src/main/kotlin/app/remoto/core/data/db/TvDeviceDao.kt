package app.remoto.core.data.db

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface TvDeviceDao {
    /** Most recently used first, never-connected TVs last (alphabetically). */
    @Query("SELECT * FROM tv_devices ORDER BY last_connected_at IS NULL, last_connected_at DESC, name COLLATE NOCASE")
    fun observeAll(): Flow<List<TvDeviceEntity>>

    @Query("SELECT * FROM tv_devices WHERE id = :id")
    suspend fun get(id: String): TvDeviceEntity?

    @Query("SELECT * FROM tv_devices WHERE id = :id")
    fun observe(id: String): Flow<TvDeviceEntity?>

    @Upsert
    suspend fun upsert(entity: TvDeviceEntity)

    @Query("DELETE FROM tv_devices WHERE id = :id")
    suspend fun delete(id: String): Int

    @Query("UPDATE tv_devices SET name = :name WHERE id = :id")
    suspend fun rename(id: String, name: String): Int

    @Query("UPDATE tv_devices SET icon_key = :iconKey WHERE id = :id")
    suspend fun setIcon(id: String, iconKey: String): Int

    @Query("UPDATE tv_devices SET last_connected_at = :at WHERE id = :id")
    suspend fun markConnected(id: String, at: Long): Int
}
