package app.remoto.protocol.lg

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.jsonObject

/**
 * The `register` payload.
 *
 * The manifest is the widely used "LG Remote App" manifest (as shipped by lgtv2, aiowebostv, PyWebOSTV, ...).
 * Its `signed` block (appId `com.lge.test`, its `localizedAppNames` and the extra permissions such as
 * `CONTROL_INPUT_TEXT` / `CONTROL_MOUSE_AND_KEYBOARD` needed by the IME and the pointer socket) is covered by
 * LG's `signatures` entry, so it must be sent byte-for-byte unchanged: editing the appId or the names would
 * invalidate the signature and the TV would drop the signed permissions. Consequently the TV prompt and the
 * "connected devices" list show "LG Remote App", not "Remoto".
 */
internal object LgManifest {
    const val PAIRING_TYPE = "PROMPT"

    val manifest: JsonObject by lazy { Json.parseToJsonElement(MANIFEST_JSON).jsonObject }

    /** Permissions requested in the unsigned part (all granted with the PROMPT pairing). */
    val permissions: List<String> by lazy {
        (manifest["permissions"] as kotlinx.serialization.json.JsonArray).map { it.toString().trim('"') }
    }

    /** [clientKey] `null` (first pairing) omits `client-key`, which makes the TV show the prompt. */
    fun registerPayload(clientKey: String?): JsonObject = buildJsonObject {
        put("forcePairing", false)
        put("pairingType", PAIRING_TYPE)
        if (clientKey != null) put("client-key", clientKey)
        put("manifest", manifest)
    }

    private val MANIFEST_JSON = """
{
  "manifestVersion": 1,
  "appVersion": "1.1",
  "signed": {
    "created": "20140509",
    "appId": "com.lge.test",
    "vendorId": "com.lge",
    "localizedAppNames": {
      "": "LG Remote App",
      "ko-KR": "리모컨 앱",
      "zxx-XX": "ЛГ Rэмotэ AПП"
    },
    "localizedVendorNames": {
      "": "LG Electronics"
    },
    "permissions": [
      "TEST_SECURE",
      "CONTROL_INPUT_TEXT",
      "CONTROL_MOUSE_AND_KEYBOARD",
      "READ_INSTALLED_APPS",
      "READ_LGE_SDX",
      "READ_NOTIFICATIONS",
      "SEARCH",
      "WRITE_SETTINGS",
      "WRITE_NOTIFICATION_ALERT",
      "CONTROL_POWER",
      "READ_CURRENT_CHANNEL",
      "READ_RUNNING_APPS",
      "READ_UPDATE_INFO",
      "UPDATE_FROM_REMOTE_APP",
      "READ_LGE_TV_INPUT_EVENTS",
      "READ_TV_CURRENT_TIME"
    ],
    "serial": "2f930e2d2cfe083771f68e4fe7bb07"
  },
  "permissions": [
    "LAUNCH",
    "LAUNCH_WEBAPP",
    "APP_TO_APP",
    "CLOSE",
    "TEST_OPEN",
    "TEST_PROTECTED",
    "CONTROL_AUDIO",
    "CONTROL_DISPLAY",
    "CONTROL_INPUT_JOYSTICK",
    "CONTROL_INPUT_MEDIA_RECORDING",
    "CONTROL_INPUT_MEDIA_PLAYBACK",
    "CONTROL_INPUT_TV",
    "CONTROL_POWER",
    "READ_APP_STATUS",
    "READ_CURRENT_CHANNEL",
    "READ_INPUT_DEVICE_LIST",
    "READ_NETWORK_STATE",
    "READ_RUNNING_APPS",
    "READ_TV_CHANNEL_LIST",
    "WRITE_NOTIFICATION_TOAST",
    "READ_POWER_STATE",
    "READ_COUNTRY_INFO",
    "READ_SETTINGS",
    "CONTROL_TV_SCREEN",
    "CONTROL_TV_STANBY",
    "CONTROL_FAVORITE_GROUP",
    "CONTROL_USER_INFO",
    "CHECK_BLUETOOTH_DEVICE",
    "CONTROL_BLUETOOTH",
    "CONTROL_TIMER_INFO",
    "STB_INTERNAL_CONNECTION",
    "CONTROL_RECORDING",
    "READ_RECORDING_STATE",
    "WRITE_RECORDING_LIST",
    "READ_RECORDING_LIST",
    "READ_RECORDING_SCHEDULE",
    "WRITE_RECORDING_SCHEDULE",
    "READ_STORAGE_DEVICE_LIST",
    "READ_TV_PROGRAM_INFO",
    "CONTROL_BOX_CHANNEL",
    "READ_TV_ACR_AUTH_TOKEN",
    "READ_TV_CONTENT_STATE",
    "READ_TV_CURRENT_TIME",
    "ADD_LAUNCHER_CHANNEL",
    "SET_CHANNEL_SKIP",
    "RELEASE_CHANNEL_SKIP",
    "CONTROL_CHANNEL_BLOCK",
    "DELETE_SELECT_CHANNEL",
    "CONTROL_CHANNEL_GROUP",
    "SCAN_TV_CHANNELS",
    "CONTROL_TV_POWER",
    "CONTROL_WOL"
  ],
  "signatures": [
    {
      "signatureVersion": 1,
      "signature": "eyJhbGdvcml0aG0iOiJSU0EtU0hBMjU2Iiwia2V5SWQiOiJ0ZXN0LXNpZ25pbmctY2VydCIsInNpZ25hdHVyZVZlcnNpb24iOjF9.hrVRgjCwXVvE2OOSpDZ58hR+59aFNwYDyjQgKk3auukd7pcegmE2CzPCa0bJ0ZsRAcKkCTJrWo5iDzNhMBWRyaMOv5zWSrthlf7G128qvIlpMT0YNY+n/FaOHE73uLrS/g7swl3/qH/BGFG2Hu4RlL48eb3lLKqTt2xKHdCs6Cd4RMfJPYnzgvI4BNrFUKsjkcu+WD4OO2A27Pq1n50cMchmcaXadJhGrOqH5YmHdOCj5NSHzJYrsW0HPlpuAx/ECMeIZYDh6RMqaFM2DXzdKX9NmmyqzJ3o/0lkk/N97gfVRLW5hA29yeAwaCViZNCP8iC9aO0q9fQojoa7NQnAtw=="
    }
  ]
}
""".trimIndent()
}
