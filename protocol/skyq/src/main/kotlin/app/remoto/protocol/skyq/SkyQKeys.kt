package app.remoto.protocol.skyq

import app.remoto.core.model.RemoteKey

/**
 * Sky Q remote command codes (the numbers the box accepts on TCP 49160), as published by the community projects
 * `dalhundal/sky-remote` and `RogerSelwyn/skyq_remote` (pyskyqremote). Sky has never documented them.
 */
object SkyQCodes {
    const val POWER = 0
    const val SELECT = 1
    const val BACKUP = 2
    const val CHANNEL_UP = 6
    const val CHANNEL_DOWN = 7
    /** "interactive" on Sky+, the sidebar on Sky Q. */
    const val INTERACTIVE = 8
    const val HELP = 9
    /** "services" and "search" share a code. */
    const val SERVICES = 10
    const val SEARCH = 10
    /** "tvguide" and "home" share a code: on Sky Q it opens the TV guide. */
    const val TV_GUIDE = 11
    const val INFO = 14
    const val TEXT = 15
    const val UP = 16
    const val DOWN = 17
    const val LEFT = 18
    const val RIGHT = 19
    const val RED = 32
    const val GREEN = 33
    const val YELLOW = 34
    const val BLUE = 35
    const val DIGIT_0 = 48
    const val PLAY = 64
    const val PAUSE = 65
    const val STOP = 66
    const val RECORD = 67
    const val FAST_FORWARD = 69
    const val REWIND = 71
    const val BOX_OFFICE = 240
    /** The Sky logo button: opens the Sky Q Home menu. */
    const val SKY = 241
}

/** [RemoteKey] → Sky Q code. Keys missing from this table (volume, mute, input, …) cannot be sent to the box. */
internal object SkyQKeys {

    /**
     * Fixed mappings. [RemoteKey.PLAY_PAUSE] is resolved by the controller (Sky Q has separate play and pause codes),
     * and the power keys are sent as [SkyQCodes.POWER] (a toggle) by the controller according to the power state.
     *
     * HOME → [SkyQCodes.SKY] (241): on Sky Q the Sky button is the Home key; code 11 ("home"/"tvguide") opens the guide.
     */
    val map: Map<RemoteKey, Int> = buildMap {
        put(RemoteKey.POWER, SkyQCodes.POWER)
        put(RemoteKey.POWER_ON, SkyQCodes.POWER)
        put(RemoteKey.POWER_OFF, SkyQCodes.POWER)
        put(RemoteKey.UP, SkyQCodes.UP)
        put(RemoteKey.DOWN, SkyQCodes.DOWN)
        put(RemoteKey.LEFT, SkyQCodes.LEFT)
        put(RemoteKey.RIGHT, SkyQCodes.RIGHT)
        put(RemoteKey.OK, SkyQCodes.SELECT)
        put(RemoteKey.ENTER, SkyQCodes.SELECT)
        put(RemoteKey.BACK, SkyQCodes.BACKUP)
        put(RemoteKey.HOME, SkyQCodes.SKY)
        put(RemoteKey.MENU, SkyQCodes.SERVICES)
        put(RemoteKey.PLAY, SkyQCodes.PLAY)
        put(RemoteKey.PAUSE, SkyQCodes.PAUSE)
        put(RemoteKey.PLAY_PAUSE, SkyQCodes.PAUSE) // placeholder: the controller toggles play / pause
        put(RemoteKey.STOP, SkyQCodes.STOP)
        put(RemoteKey.FAST_FORWARD, SkyQCodes.FAST_FORWARD)
        put(RemoteKey.REWIND, SkyQCodes.REWIND)
        put(RemoteKey.CHANNEL_UP, SkyQCodes.CHANNEL_UP)
        put(RemoteKey.CHANNEL_DOWN, SkyQCodes.CHANNEL_DOWN)
        put(RemoteKey.INFO, SkyQCodes.INFO)
        put(RemoteKey.GUIDE, SkyQCodes.TV_GUIDE)
        put(RemoteKey.SEARCH, SkyQCodes.SEARCH)
        put(RemoteKey.RED, SkyQCodes.RED)
        put(RemoteKey.GREEN, SkyQCodes.GREEN)
        put(RemoteKey.YELLOW, SkyQCodes.YELLOW)
        put(RemoteKey.BLUE, SkyQCodes.BLUE)
        val digits = listOf(
            RemoteKey.DIGIT_0, RemoteKey.DIGIT_1, RemoteKey.DIGIT_2, RemoteKey.DIGIT_3, RemoteKey.DIGIT_4,
            RemoteKey.DIGIT_5, RemoteKey.DIGIT_6, RemoteKey.DIGIT_7, RemoteKey.DIGIT_8, RemoteKey.DIGIT_9,
        )
        digits.forEachIndexed { i, key -> put(key, SkyQCodes.DIGIT_0 + i) }
    }

    /**
     * The 8-byte packet for [code]: `[4, down, 0, 0, 0, 0, 224 + (code shr 4), code and 15]`, `down` = 1 for the
     * press and 0 for the release (an RFB KeyEvent with key sym `0xE000 + code`).
     */
    fun packet(code: Int, pressed: Boolean): ByteArray {
        require(code in 0..0xFF) { "Sky Q code out of range: $code" }
        return byteArrayOf(4, if (pressed) 1 else 0, 0, 0, 0, 0, (224 + (code shr 4)).toByte(), (code and 15).toByte())
    }
}
