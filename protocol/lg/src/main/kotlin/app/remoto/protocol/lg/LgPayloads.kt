package app.remoto.protocol.lg

import app.remoto.core.model.PowerState
import app.remoto.core.model.VolumeState
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull

internal fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString || it.content != "null" }?.content
internal fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject
internal fun JsonObject.int(key: String): Int? = (this[key] as? JsonPrimitive)?.let { it.intOrNull ?: it.content.toIntOrNull() }
internal fun JsonObject.bool(key: String): Boolean? = (this[key] as? JsonPrimitive)?.let { it.booleanOrNull ?: it.intOrNull?.let { n -> n != 0 } }

/** An entry of `com.webos.applicationManager/listLaunchPoints`. */
internal data class LgLaunchPoint(val id: String, val title: String)

internal object LgPayloads {

    /**
     * `audio/getVolume` (and its subscription events). Handles both shapes:
     * - up to webOS 4.x: `{"volume":12,"muted":false,"volumeMax":100}`,
     * - webOS 5+: `{"volumeStatus":{"volume":12,"muteStatus":false,"maxVolume":100,...}}`.
     * Partial events keep the [previous] values; a negative volume (external speaker / optical output) is unknown.
     */
    fun volume(payload: JsonObject, previous: VolumeState?): VolumeState? {
        val status = payload.obj("volumeStatus")
        val max = (status?.int("maxVolume") ?: payload.int("volumeMax") ?: payload.int("maxVolume"))
            ?.takeIf { it > 0 } ?: previous?.max ?: DEFAULT_MAX_VOLUME
        val level = (status?.int("volume") ?: payload.int("volume"))?.takeIf { it >= 0 } ?: previous?.level ?: return null
        val muted = status?.bool("muteStatus") ?: payload.bool("muted") ?: payload.bool("mute") ?: previous?.muted ?: false
        return VolumeState(level.coerceIn(0, max), max, muted)
    }

    /**
     * `com.webos.service.tvpower/power/getPowerState`: `{"state":"Active"}`, `"Active Standby"` (Quick Start+,
     * the socket stays up), `"Suspend"`, `"Screen Off"` (TV on, panel off), `"Screen Saver"`, `"Power Off"`;
     * `processing` (e.g. `"Request Power Off"`, `"Prepare Suspend"`) announces a transition.
     */
    fun powerState(payload: JsonObject): PowerState {
        val processing = payload.string("processing").orEmpty()
        if (TRANSITION_TO_STANDBY.any { processing.contains(it, ignoreCase = true) }) return PowerState.STANDBY
        return when (payload.string("state")) {
            "Active", "Screen Off", "Screen Saver" -> PowerState.ON
            "Active Standby", "Suspend", "Power Off" -> PowerState.STANDBY
            else -> PowerState.UNKNOWN
        }
    }

    fun launchPoints(payload: JsonObject): List<LgLaunchPoint> =
        (payload["launchPoints"] as? JsonArray).orEmpty().mapNotNull { element ->
            val point = element as? JsonObject ?: return@mapNotNull null
            val id = point.string("id") ?: return@mapNotNull null
            LgLaunchPoint(id, point.string("title").orEmpty())
        }

    /**
     * MAC addresses from `com.webos.service.connectionmanager/getinfo`
     * (`{"wiredInfo":{"macAddress":..},"wifiInfo":{"macAddress":..}}`), the interface named in [connectedInterface]
     * first, then wired, then Wi-Fi.
     */
    fun connectionMacs(payload: JsonObject, connectedInterface: String?): List<String> {
        val wired = payload.obj("wiredInfo")?.string("macAddress")?.let(::normalizeMac)
        val wifi = payload.obj("wifiInfo")?.string("macAddress")?.let(::normalizeMac)
        val ordered = if (connectedInterface == "wifi") listOf(wifi, wired) else listOf(wired, wifi)
        return ordered.filterNotNull().distinct()
    }

    /** `"wired"` or `"wifi"` when `connectionmanager/getStatus` says that interface is connected. */
    fun connectedInterface(payload: JsonObject): String? = when {
        payload.obj("wired")?.string("state") == "connected" -> "wired"
        payload.obj("wifi")?.string("state") == "connected" -> "wifi"
        else -> null
    }

    /** First `macAddress` anywhere in [element] (used on `system/getSystemInfo`, whose shape varies). */
    fun findMac(element: JsonElement?): String? = when (element) {
        is JsonObject -> element.string("macAddress")?.let(::normalizeMac)
            ?: element.values.firstNotNullOfOrNull { findMac(it) }
        is JsonArray -> element.firstNotNullOfOrNull { findMac(it) }
        else -> null
    }

    /** `AA:BB:CC:DD:EE:FF`, or `null` when [raw] is not a usable MAC. */
    fun normalizeMac(raw: String): String? {
        val hex = raw.filter { it.isLetterOrDigit() }.uppercase()
        if (hex.length != 12 || hex.any { it !in "0123456789ABCDEF" } || hex == "000000000000") return null
        return hex.chunked(2).joinToString(":")
    }

    const val DEFAULT_MAX_VOLUME = 100
    private val TRANSITION_TO_STANDBY = listOf("Power Off", "Suspend", "Standby")
}
