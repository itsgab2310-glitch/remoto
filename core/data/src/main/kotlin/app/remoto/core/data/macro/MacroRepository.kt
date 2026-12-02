package app.remoto.core.data.macro

import app.remoto.core.data.db.MacroDao
import app.remoto.core.data.db.toEntity
import app.remoto.core.data.db.toModel
import app.remoto.core.model.Macro
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject

/** Saved macros ("scene"), in the user's order. Unlimited. */
interface MacroRepository {
    val macros: Flow<List<Macro>>

    fun observe(id: String): Flow<Macro?>

    suspend fun get(id: String): Macro?

    suspend fun getAll(): List<Macro>

    /** Inserts (at the end) or updates the macro with the same [Macro.id], keeping its position. */
    suspend fun save(macro: Macro)

    suspend fun delete(id: String)

    /** Puts the macros in the order of [ids]. */
    suspend fun reorder(ids: List<String>)

    /** Replaces everything with [macros] (in that order). Used by backup restore. */
    suspend fun replaceAll(macros: List<Macro>)
}

/** [MacroRepository] backed by Room. */
class RoomMacroRepository @Inject constructor(private val dao: MacroDao) : MacroRepository {
    override val macros: Flow<List<Macro>> = dao.observeAll().map { list -> list.map { it.toModel() } }

    override fun observe(id: String): Flow<Macro?> = dao.observe(id).map { it?.toModel() }

    override suspend fun get(id: String): Macro? = dao.get(id)?.toModel()

    override suspend fun getAll(): List<Macro> = dao.getAll().map { it.toModel() }

    override suspend fun save(macro: Macro) {
        require(macro.name.isNotBlank()) { "Name must not be blank" }
        val existing = dao.get(macro.id)
        val position = existing?.position ?: (dao.maxPosition() + 1)
        val createdAt = existing?.createdAt ?: System.currentTimeMillis()
        dao.upsert(macro.copy(name = macro.name.trim()).toEntity(position, createdAt))
    }

    override suspend fun delete(id: String) {
        dao.delete(id)
    }

    override suspend fun reorder(ids: List<String>) = dao.reorder(ids)

    override suspend fun replaceAll(macros: List<Macro>) {
        dao.deleteAll()
        val now = System.currentTimeMillis()
        dao.upsertAll(macros.mapIndexed { index, macro -> macro.toEntity(index, now) })
    }
}
