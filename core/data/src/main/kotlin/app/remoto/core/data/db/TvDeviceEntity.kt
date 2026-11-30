package app.remoto.core.data.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey
import app.remoto.core.model.TvBrand
import app.remoto.core.model.TvDevice
import app.remoto.core.model.TvProtocol

/** Room row for a saved TV. Mirrors [TvDevice] one-to-one. */
@Entity(tableName = "tv_devices")
data class TvDeviceEntity(
    @PrimaryKey val id: String,
    val name: String,
    val host: String,
    val protocol: TvProtocol,
    val brand: TvBrand,
    val port: Int?,
    @ColumnInfo(name = "mac_address") val macAddress: String?,
    val model: String?,
    @ColumnInfo(name = "icon_key") val iconKey: String,
    @ColumnInfo(name = "secondary_protocols") val secondaryProtocols: List<TvProtocol>,
    @ColumnInfo(name = "last_connected_at") val lastConnectedAt: Long?,
)

internal fun TvDeviceEntity.toModel() = TvDevice(
    id = id,
    name = name,
    host = host,
    protocol = protocol,
    brand = brand,
    port = port,
    macAddress = macAddress,
    model = model,
    iconKey = iconKey,
    secondaryProtocols = secondaryProtocols,
    lastConnectedAt = lastConnectedAt,
)

internal fun TvDevice.toEntity() = TvDeviceEntity(
    id = id,
    name = name,
    host = host,
    protocol = protocol,
    brand = brand,
    port = port,
    macAddress = macAddress,
    model = model,
    iconKey = iconKey,
    secondaryProtocols = secondaryProtocols,
    lastConnectedAt = lastConnectedAt,
)
