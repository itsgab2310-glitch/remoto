package app.remoto.core.data

import app.remoto.core.data.db.TvDeviceDao
import app.remoto.core.data.db.toEntity
import app.remoto.core.data.db.toModel
import app.remoto.core.model.TvDevice
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject

/** Saved TVs. */
interface TvRepository {
    /** All saved TVs, most recently connected first. */
    val devices: Flow<List<TvDevice>>

    fun observe(id: String): Flow<TvDevice?>

    suspend fun get(id: String): TvDevice?

    /** Inserts or replaces the TV with the same [TvDevice.id]. */
    suspend fun upsert(device: TvDevice)

    suspend fun delete(id: String)

    suspend fun rename(id: String, name: String)

    suspend fun setIcon(id: String, iconKey: String)

    /** Records a successful connection at [at] (epoch millis). */
    suspend fun markConnected(id: String, at: Long = System.currentTimeMillis())
}

/** [TvRepository] backed by Room. */
class RoomTvRepository @Inject constructor(private val dao: TvDeviceDao) : TvRepository {
    override val devices: Flow<List<TvDevice>> = dao.observeAll().map { list -> list.map { it.toModel() } }

    override fun observe(id: String): Flow<TvDevice?> = dao.observe(id).map { it?.toModel() }

    override suspend fun get(id: String): TvDevice? = dao.get(id)?.toModel()

    override suspend fun upsert(device: TvDevice) = dao.upsert(device.toEntity())

    override suspend fun delete(id: String) {
        dao.delete(id)
    }

    override suspend fun rename(id: String, name: String) {
        require(name.isNotBlank()) { "Name must not be blank" }
        dao.rename(id, name.trim())
    }

    override suspend fun setIcon(id: String, iconKey: String) {
        dao.setIcon(id, iconKey)
    }

    override suspend fun markConnected(id: String, at: Long) {
        dao.markConnected(id, at)
    }
}
