package app.remoto.protocol.lg

import app.remoto.core.model.KnownApp
import app.remoto.core.model.RemoteKey
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** SSAP endpoints used by the controller. */
internal object Ssap {
    const val VOLUME_UP = "ssap://audio/volumeUp"
    const val VOLUME_DOWN = "ssap://audio/volumeDown"
    const val SET_MUTE = "ssap://audio/setMute"
    const val SET_VOLUME = "ssap://audio/setVolume"
    const val GET_VOLUME = "ssap://audio/getVolume"
    const val CHANNEL_UP = "ssap://tv/channelUp"
    const val CHANNEL_DOWN = "ssap://tv/channelDown"
    const val PLAY = "ssap://media.controls/play"
    const val PAUSE = "ssap://media.controls/pause"
    const val STOP = "ssap://media.controls/stop"
    const val FAST_FORWARD = "ssap://media.controls/fastForward"
    const val REWIND = "ssap://media.controls/rewind"
    const val TURN_OFF = "ssap://system/turnOff"
    const val TURN_ON_SCREEN = "ssap://com.webos.service.tvpower/power/turnOnScreen"
    const val POWER_STATE = "ssap://com.webos.service.tvpower/power/getPowerState"
    const val LAUNCH = "ssap://system.launcher/launch"
    const val APP_STATE = "ssap://system.launcher/getAppState"
    const val LAUNCH_POINTS = "ssap://com.webos.applicationManager/listLaunchPoints"
    const val INSERT_TEXT = "ssap://com.webos.service.ime/insertText"
    const val SEND_ENTER = "ssap://com.webos.service.ime/sendEnterKey"
    const val DELETE_CHARACTERS = "ssap://com.webos.service.ime/deleteCharacters"
    const val POINTER_SOCKET = "ssap://com.webos.service.networkinput/getPointerInputSocket"
    const val CONNECTION_INFO = "ssap://com.webos.service.connectionmanager/getinfo"
    const val CONNECTION_STATUS = "ssap://com.webos.service.connectionmanager/getStatus"
    const val SYSTEM_INFO = "ssap://system/getSystemInfo"
}

/** What a [RemoteKey] turns into on a webOS TV. */
internal sealed interface LgCommand {
    /** A button frame on the pointer-input socket. */
    data class Button(val name: String) : LgCommand

    /** A plain SSAP request. */
    data class Request(val uri: String, val payload: JsonObject? = null) : LgCommand

    /** Launch an app (system.launcher/launch). */
    data class Launch(val appId: String) : LgCommand

    /** `audio/setMute` with the opposite of the known mute state (the MUTE button when unknown). */
    data object ToggleMute : LgCommand

    /** Alternates `media.controls/pause` and `media.controls/play` (webOS has no play/pause toggle). */
    data object PlayPause : LgCommand

    /** `system/turnOff`, or [PowerOn] while the TV reports standby (Quick Start+ keeps the socket up). */
    data object PowerToggle : LgCommand

    /** Turns the panel back on when the TV is in "Screen Off"; best effort (a TV that is off needs Wake-on-LAN). */
    data object PowerOn : LgCommand
}

internal object LgKeys {
    /** Every [RemoteKey]; `when` is exhaustive so a new key cannot be forgotten. */
    fun command(key: RemoteKey): LgCommand = when (key) {
        RemoteKey.POWER -> LgCommand.PowerToggle
        RemoteKey.POWER_OFF -> LgCommand.Request(Ssap.TURN_OFF)
        RemoteKey.POWER_ON -> LgCommand.PowerOn
        RemoteKey.UP -> LgCommand.Button("UP")
        RemoteKey.DOWN -> LgCommand.Button("DOWN")
        RemoteKey.LEFT -> LgCommand.Button("LEFT")
        RemoteKey.RIGHT -> LgCommand.Button("RIGHT")
        RemoteKey.OK -> LgCommand.Button("ENTER")
        RemoteKey.BACK -> LgCommand.Button("BACK")
        RemoteKey.HOME -> LgCommand.Button("HOME")
        RemoteKey.MENU -> LgCommand.Button("MENU")
        RemoteKey.SETTINGS -> LgCommand.Button("QMENU")
        RemoteKey.PLAY -> LgCommand.Request(Ssap.PLAY)
        RemoteKey.PAUSE -> LgCommand.Request(Ssap.PAUSE)
        RemoteKey.PLAY_PAUSE -> LgCommand.PlayPause
        RemoteKey.STOP -> LgCommand.Request(Ssap.STOP)
        RemoteKey.FAST_FORWARD -> LgCommand.Request(Ssap.FAST_FORWARD)
        RemoteKey.REWIND -> LgCommand.Request(Ssap.REWIND)
        // No "next/previous track" in SSAP: the remote's skip buttons are FASTFORWARD/REWIND on the pointer socket.
        RemoteKey.NEXT -> LgCommand.Button("FASTFORWARD")
        RemoteKey.PREVIOUS -> LgCommand.Button("REWIND")
        RemoteKey.VOLUME_UP -> LgCommand.Request(Ssap.VOLUME_UP)
        RemoteKey.VOLUME_DOWN -> LgCommand.Request(Ssap.VOLUME_DOWN)
        RemoteKey.MUTE -> LgCommand.ToggleMute
        RemoteKey.CHANNEL_UP -> LgCommand.Request(Ssap.CHANNEL_UP)
        RemoteKey.CHANNEL_DOWN -> LgCommand.Request(Ssap.CHANNEL_DOWN)
        RemoteKey.INPUT -> LgCommand.Button("INPUT_HUB")
        RemoteKey.INFO -> LgCommand.Button("INFO")
        RemoteKey.GUIDE -> LgCommand.Button("GUIDE")
        RemoteKey.SEARCH -> LgCommand.Launch(SEARCH_APP)
        RemoteKey.ASSISTANT -> LgCommand.Launch(VOICE_APP)
        RemoteKey.CAPTIONS -> LgCommand.Button("CC")
        RemoteKey.DIGIT_0 -> LgCommand.Button("0")
        RemoteKey.DIGIT_1 -> LgCommand.Button("1")
        RemoteKey.DIGIT_2 -> LgCommand.Button("2")
        RemoteKey.DIGIT_3 -> LgCommand.Button("3")
        RemoteKey.DIGIT_4 -> LgCommand.Button("4")
        RemoteKey.DIGIT_5 -> LgCommand.Button("5")
        RemoteKey.DIGIT_6 -> LgCommand.Button("6")
        RemoteKey.DIGIT_7 -> LgCommand.Button("7")
        RemoteKey.DIGIT_8 -> LgCommand.Button("8")
        RemoteKey.DIGIT_9 -> LgCommand.Button("9")
        RemoteKey.RED -> LgCommand.Button("RED")
        RemoteKey.GREEN -> LgCommand.Button("GREEN")
        RemoteKey.YELLOW -> LgCommand.Button("YELLOW")
        RemoteKey.BLUE -> LgCommand.Button("BLUE")
        RemoteKey.DEL -> LgCommand.Request(Ssap.DELETE_CHARACTERS, buildJsonObject { put("count", 1) })
        RemoteKey.ENTER -> LgCommand.Request(Ssap.SEND_ENTER)
    }

    /** webOS search app (the magnifier on the Magic Remote home bar). */
    const val SEARCH_APP = "com.webos.app.searchapp"

    /** webOS voice recognition / ThinQ AI (the microphone button). */
    const val VOICE_APP = "com.webos.app.voice"
}

internal object LgApps {
    /** Known webOS app ids, most likely first. Tried before falling back to the installed launch points. */
    fun appIds(app: KnownApp): List<String> = when (app) {
        KnownApp.NETFLIX -> listOf("netflix")
        KnownApp.YOUTUBE -> listOf("youtube.leanback.v4")
        KnownApp.PRIME_VIDEO -> listOf("amazon")
        KnownApp.DISNEY_PLUS -> listOf("com.disney.disneyplus-prod")
        // The RaiPlay webOS id differs per region/store build: found through the launch points by title.
        KnownApp.RAIPLAY -> emptyList()
        KnownApp.SPOTIFY -> listOf("spotify-beehive")
    }

    /** Launch-point titles that identify [app], normalized (see [normalize]); the first ones are exact names. */
    private fun titles(app: KnownApp): List<String> = when (app) {
        KnownApp.NETFLIX -> listOf("netflix")
        KnownApp.YOUTUBE -> listOf("youtube")
        KnownApp.PRIME_VIDEO -> listOf("primevideo", "amazonprimevideo", "amazonprime", "primevideo")
        KnownApp.DISNEY_PLUS -> listOf("disney+", "disneyplus")
        KnownApp.RAIPLAY -> listOf("raiplay")
        KnownApp.SPOTIFY -> listOf("spotify", "spotifymusic")
    }.distinct()

    /**
     * Finds [app] among the installed launch points: by known id, then by exact title, then by a title that starts
     * with or contains the name, then by an id that contains it (e.g. `it.rai.raiplay`). Prefers the exact
     * "YouTube" over "YouTube Kids".
     */
    fun find(app: KnownApp, points: List<LgLaunchPoint>): LgLaunchPoint? {
        val ids = appIds(app)
        points.firstOrNull { it.id in ids }?.let { return it }
        val names = titles(app)
        val normalized = points.map { it to normalize(it.title) }
        normalized.firstOrNull { (_, title) -> title in names }?.let { return it.first }
        normalized.firstOrNull { (_, title) -> names.any { title.startsWith(it) } }?.let { return it.first }
        normalized.firstOrNull { (_, title) -> names.any { title.contains(it) } }?.let { return it.first }
        return points.firstOrNull { point -> names.any { normalize(point.id).contains(it.trimEnd('+')) } }
    }

    /** Lowercase letters, digits and `+` only: "Disney+" → "disney+", "Prime Video" → "primevideo". */
    fun normalize(text: String): String = text.lowercase().filter { it.isLetterOrDigit() || it == '+' }
}
