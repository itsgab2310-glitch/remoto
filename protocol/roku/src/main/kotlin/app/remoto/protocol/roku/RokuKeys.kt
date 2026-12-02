package app.remoto.protocol.roku

import app.remoto.core.model.RemoteKey
import java.net.URLEncoder

/** [RemoteKey] → ECP key name. Keys missing from this table have no ECP equivalent. */
internal object RokuKeys {

    val map: Map<RemoteKey, String> = buildMap {
        put(RemoteKey.POWER, "Power")
        put(RemoteKey.POWER_ON, "PowerOn")
        put(RemoteKey.POWER_OFF, "PowerOff")
        put(RemoteKey.UP, "Up")
        put(RemoteKey.DOWN, "Down")
        put(RemoteKey.LEFT, "Left")
        put(RemoteKey.RIGHT, "Right")
        put(RemoteKey.OK, "Select")
        put(RemoteKey.BACK, "Back")
        put(RemoteKey.HOME, "Home")
        put(RemoteKey.MENU, "Info") // the "*" options key
        put(RemoteKey.INFO, "Info")
        put(RemoteKey.PLAY, "Play") // Roku has a single play/pause toggle
        put(RemoteKey.PAUSE, "Play")
        put(RemoteKey.PLAY_PAUSE, "Play")
        put(RemoteKey.FAST_FORWARD, "Fwd")
        put(RemoteKey.REWIND, "Rev")
        put(RemoteKey.PREVIOUS, "InstantReplay")
        put(RemoteKey.VOLUME_UP, "VolumeUp")
        put(RemoteKey.VOLUME_DOWN, "VolumeDown")
        put(RemoteKey.MUTE, "VolumeMute")
        put(RemoteKey.CHANNEL_UP, "ChannelUp")
        put(RemoteKey.CHANNEL_DOWN, "ChannelDown")
        put(RemoteKey.SEARCH, "Search")
        put(RemoteKey.DEL, "Backspace")
        put(RemoteKey.ENTER, "Enter")
        val digits = listOf(
            RemoteKey.DIGIT_0, RemoteKey.DIGIT_1, RemoteKey.DIGIT_2, RemoteKey.DIGIT_3, RemoteKey.DIGIT_4,
            RemoteKey.DIGIT_5, RemoteKey.DIGIT_6, RemoteKey.DIGIT_7, RemoteKey.DIGIT_8, RemoteKey.DIGIT_9,
        )
        digits.forEachIndexed { i, key -> put(key, "Lit_$i") }
    }

    /**
     * ECP literal for one Unicode code point, already percent-encoded for a URL path segment
     * (UTF-8; space as `%20`, `/` as `%2F`, `&` as `%26`).
     */
    fun literal(codePoint: Int): String {
        val encoded = URLEncoder.encode(String(Character.toChars(codePoint)), Charsets.UTF_8.name())
            .replace("+", "%20")
            .replace("*", "%2A")
        return "Lit_$encoded"
    }

    /** Splits [text] into code points (emoji / surrogate pairs stay whole). */
    fun literals(text: String): List<String> = text.codePoints().toArray().map(::literal)
}
