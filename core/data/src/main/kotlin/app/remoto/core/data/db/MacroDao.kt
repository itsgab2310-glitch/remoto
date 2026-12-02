package app.remoto.core.data.db

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface MacroDao {
    @Query("SELECT * FROM macros ORDER BY position, created_at")
    fun observeAll(): Flow<List<MacroEntity>>

    @Query("SELECT * FROM macros ORDER BY position, created_at")
    suspend fun getAll(): List<MacroEntity>

    @Query("SELECT * FROM macros WHERE id = :id")
    suspend fun get(id: String): MacroEntity?

    @Query("SELECT * FROM macros WHERE id = :id")
    fun observe(id: String): Flow<MacroEntity?>

    @Query("SELECT COALESCE(MAX(position), -1) FROM macros")
    suspend fun maxPosition(): Int

    @Upsert
    suspend fun upsert(entity: MacroEntity)

    @Upsert
    suspend fun upsertAll(entities: List<MacroEntity>)

    @Query("DELETE FROM macros WHERE id = :id")
    suspend fun delete(id: String): Int

    @Query("DELETE FROM macros")
    suspend fun deleteAll()

    @Query("UPDATE macros SET position = :position WHERE id = :id")
    suspend fun setPosition(id: String, position: Int)

    /** Rewrites positions so they follow [ids] (ids not listed keep theirs, after the listed ones). */
    @Transaction
    suspend fun reorder(ids: List<String>) {
        ids.forEachIndexed { index, id -> setPosition(id, index) }
    }
}
