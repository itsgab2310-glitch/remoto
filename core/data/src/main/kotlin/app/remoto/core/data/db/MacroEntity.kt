package app.remoto.core.data.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey
import app.remoto.core.data.json.RemotoJson
import app.remoto.core.model.Macro

/**
 * Room row for a [Macro]. Steps are stored as a JSON array (see [RemotoJson.encodeSteps]) so new step types never
 * need a schema change. [position] orders the list (ascending).
 */
@Entity(tableName = "macros")
data class MacroEntity(
    @PrimaryKey val id: String,
    val name: String,
    @ColumnInfo(name = "icon_key") val iconKey: String,
    @ColumnInfo(name = "device_id") val deviceId: String?,
    @ColumnInfo(name = "steps_json") val stepsJson: String,
    val position: Int,
    @ColumnInfo(name = "created_at") val createdAt: Long,
)

internal fun MacroEntity.toModel() = Macro(
    id = id,
    name = name,
    iconKey = iconKey,
    deviceId = deviceId,
    steps = RemotoJson.decodeSteps(stepsJson),
)

internal fun Macro.toEntity(position: Int, createdAt: Long) = MacroEntity(
    id = id,
    name = name,
    iconKey = iconKey,
    deviceId = deviceId,
    stepsJson = RemotoJson.encodeSteps(steps),
    position = position,
    createdAt = createdAt,
)
