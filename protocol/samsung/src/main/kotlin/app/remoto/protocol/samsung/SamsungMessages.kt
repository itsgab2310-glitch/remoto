package app.remoto.protocol.samsung

import app.remoto.core.model.KeyAction
import app.remoto.core.model.PowerState
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import java.util.Base64

/** JSON messages of the Samsung Tizen remote-control WebSocket channel (`samsung.remote.control`). */
internal object SamsungMessages {
    const val EVENT_CONNECT = "ms.channel.connect"
    const val EVENT_UNAUTHORIZED = "ms.channel.unauthorized"
    const val EVENT_TIMEOUT = "ms.channel.timeOut"
    const val EVENT_ERROR = "ms.error"
    const val EVENT_IME_START = "ms.remote.imeStart"
    const val EVENT_IME_END = "ms.remote.imeEnd"
    const val EVENT_INSTALLED_APPS = "ed.installedApp.get"

    /** `Click` for a press, `Press` / `Release` for hold-to-repeat. */
    fun keyCommand(action: KeyAction): String = when (action) {
        KeyAction.PRESS -> "Click"
        KeyAction.DOWN -> "Press"
        KeyAction.UP -> "Release"
    }

    fun key(code: String, action: KeyAction): String = buildJsonObject {
        put("method", "ms.remote.control")
        putJsonObject("params") {
            put("Cmd", keyCommand(action))
            put("DataOfCmd", code)
            put("Option", "false")
            put("TypeOfRemote", "SendRemoteKey")
        }
    }.toString()

    /**
     * Relative mouse move of the Tizen "ProcessMouseDevice" remote (as in samsungctl / SmartThings' virtual mouse):
     * `Position {x, y, Time}`, `Time` = sender clock in ms as a string. Best-effort: some models ignore it.
     */
    fun mouseMove(dx: Int, dy: Int, timeMs: Long): String = buildJsonObject {
        put("method", "ms.remote.control")
        putJsonObject("params") {
            put("Cmd", "Move")
            putJsonObject("Position") {
                put("x", dx)
                put("y", dy)
                put("Time", timeMs.toString())
            }
            put("TypeOfRemote", "ProcessMouseDevice")
        }
    }.toString()

    /** Left click of the "ProcessMouseDevice" remote. */
    fun mouseLeftClick(): String = buildJsonObject {
        put("method", "ms.remote.control")
        putJsonObject("params") {
            put("Cmd", "LeftClick")
            put("TypeOfRemote", "ProcessMouseDevice")
        }
    }.toString()

    fun text(text: String): String = buildJsonObject {
        put("method", "ms.remote.control")
        putJsonObject("params") {
            put("Cmd", base64(text))
            put("DataOfCmd", "base64")
            put("TypeOfRemote", "SendInputString")
        }
    }.toString()

    fun launchApp(appId: String, actionType: String): String = buildJsonObject {
        put("method", "ms.channel.emit")
        putJsonObject("params") {
            put("event", "ed.apps.launch")
            put("to", "host")
            putJsonObject("data") {
                put("appId", appId)
                put("action_type", actionType)
            }
        }
    }.toString()

    fun installedApps(): String = buildJsonObject {
        put("method", "ms.channel.emit")
        putJsonObject("params") {
            put("event", EVENT_INSTALLED_APPS)
            put("to", "host")
        }
    }.toString()

    fun base64(text: String): String = Base64.getEncoder().encodeToString(text.encodeToByteArray())

    /** `{"event": ..., "data": ...}` → (event, data); `null` for anything else. */
    fun parseEvent(text: String): Pair<String, JsonElement?>? {
        val obj = runCatching { Json.parseToJsonElement(text) as? JsonObject }.getOrNull() ?: return null
        val event = obj.string("event") ?: return null
        return event to obj["data"]
    }

    /** `data.token` of `ms.channel.connect`, when the TV issued one. */
    fun token(data: JsonElement?): String? = (data as? JsonObject)?.string("token")?.takeIf { it.isNotBlank() }

    /** `data.data[]` of the `ed.installedApp.get` answer. */
    fun parseInstalledApps(data: JsonElement?): List<InstalledApp> {
        val list = ((data as? JsonObject)?.get("data") as? JsonArray) ?: (data as? JsonArray) ?: return emptyList()
        return list.mapNotNull { entry ->
            val obj = entry as? JsonObject ?: return@mapNotNull null
            val id = obj.string("appId") ?: return@mapNotNull null
            InstalledApp(id, obj.string("name").orEmpty(), (obj["app_type"] as? JsonPrimitive)?.let {
                it.intOrNull ?: it.contentOrNull?.toIntOrNull()
            })
        }
    }
}

/**
 * What `GET http://<host>:8001/api/v2/` reports (no authentication needed).
 * [powerState] is [PowerState.ON] when the TV answers without a `PowerState` field (models before ~2018 only
 * answer while on). [macAddress] is normalized to `AA:BB:CC:DD:EE:FF`.
 */
data class SamsungDeviceInfo(
    val name: String?,
    val modelName: String?,
    val macAddress: String?,
    val powerState: PowerState,
    /** `TokenAuthSupport`: `true` for TVs that use the secure port 8002 with tokens (2018+), `null` when absent. */
    val tokenAuthSupport: Boolean?,
) {
    companion object {
        fun parse(body: String): SamsungDeviceInfo {
            val root = Json.parseToJsonElement(body) as? JsonObject
                ?: throw IllegalArgumentException("Not a JSON object")
            val device = root["device"] as? JsonObject ?: JsonObject(emptyMap())
            val power = when (device.string("PowerState")?.lowercase()) {
                null, "on" -> PowerState.ON
                "standby" -> PowerState.STANDBY
                else -> PowerState.UNKNOWN
            }
            return SamsungDeviceInfo(
                name = device.string("name") ?: root.string("name"),
                modelName = device.string("modelName"),
                macAddress = normalizeMac(device.string("wifiMac")),
                powerState = power,
                tokenAuthSupport = device.string("TokenAuthSupport")?.toBooleanStrictOrNull(),
            )
        }
    }
}

/** `fc-f1-52-01-02-03` / `fc:f1:52:01:02:03` → `FC:F1:52:01:02:03`; anything else → `null`. */
internal fun normalizeMac(raw: String?): String? {
    val hex = raw?.trim()?.replace('-', ':')?.uppercase() ?: return null
    return hex.takeIf { MAC_REGEX.matches(it) && it != "00:00:00:00:00:00" }
}

private val MAC_REGEX = Regex("([0-9A-F]{2}:){5}[0-9A-F]{2}")

private fun JsonObject.string(name: String): String? = (this[name] as? JsonPrimitive)?.contentOrNull
