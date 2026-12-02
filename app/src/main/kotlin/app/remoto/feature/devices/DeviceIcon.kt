package app.remoto.feature.devices

import androidx.annotation.StringRes
import app.remoto.R

/** Icons a user can pick for a saved TV, persisted as [key] in `TvDevice.iconKey`. */
enum class DeviceIcon(val key: String, @param:StringRes @get:StringRes val labelRes: Int) {
    TV("tv", R.string.device_icon_tv),
    LIVING_ROOM("living_room", R.string.device_icon_living_room),
    BEDROOM("bedroom", R.string.device_icon_bedroom),
    KITCHEN("kitchen", R.string.device_icon_kitchen),
    OFFICE("office", R.string.device_icon_office),
    KIDS("kids", R.string.device_icon_kids),
    ;

    companion object {
        /** Unknown keys fall back to [TV]. */
        fun fromKey(key: String?): DeviceIcon = entries.firstOrNull { it.key == key } ?: TV
    }
}
