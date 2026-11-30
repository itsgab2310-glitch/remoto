package app.remoto.protocol.bravia

import app.remoto.core.model.RemoteKey
import java.util.Base64

/**
 * IRCC key names and the well-known Bravia codes used when `system.getRemoteControllerInfo` fails.
 *
 * A Bravia IRCC code is the Base64 of 13 bytes: a 4-byte code set, a 4-byte category,
 * a 4-byte command and a trailing `0x03` (e.g. Confirm = `AAAAAQAAAAEAAABlAw==` = set 1, category 1, command 0x65).
 */
internal object IrccCodes {

    /** Fallback table, keyed by lower-cased IRCC name. */
    val fallback: Map<String, String> = buildMap {
        fun tv(name: String, command: Int) = put(name.lowercase(), encode(1, 0x01, command))
        fun av(name: String, command: Int) = put(name.lowercase(), encode(2, 0x97, command))

        for (digit in 1..9) tv("Num$digit", digit - 1)
        tv("Num0", 0x09)
        tv("Enter", 0x0B)
        tv("GGuide", 0x0E)
        tv("ChannelUp", 0x10)
        tv("ChannelDown", 0x11)
        tv("VolumeUp", 0x12)
        tv("VolumeDown", 0x13)
        tv("Mute", 0x14)
        tv("TvPower", 0x15)
        tv("Input", 0x25)
        tv("WakeUp", 0x2E)
        tv("PowerOff", 0x2F)
        tv("Right", 0x33)
        tv("Left", 0x34)
        tv("Display", 0x3A)
        tv("Home", 0x60)
        tv("Exit", 0x63)
        tv("Confirm", 0x65)
        tv("Up", 0x74)
        tv("Down", 0x75)
        av("Stop", 0x18)
        av("Pause", 0x19)
        av("Play", 0x1A)
        av("Rewind", 0x1B)
        av("Forward", 0x1C)
        av("Return", 0x23)
        av("Blue", 0x24)
        av("Red", 0x25)
        av("Green", 0x26)
        av("Yellow", 0x27)
        av("SubTitle", 0x28)
        av("Options", 0x36)
        av("Prev", 0x3C)
        av("Next", 0x3D)
        put("actionmenu", encode(2, 0xC4, 0x4B))
        put("closedcaption", encode(2, 0xA4, 0x10))
    }

    /**
     * IRCC names to try for [key], in order (matched case-insensitively against the TV's list, then [fallback]).
     * Empty when Bravia IRCC has no equivalent ([RemoteKey.DEL], [RemoteKey.SEARCH], [RemoteKey.ASSISTANT]).
     * IRCC has no play/pause toggle, so [RemoteKey.PLAY_PAUSE] alternates between Pause and Play via [pauseNext].
     */
    fun namesFor(key: RemoteKey, pauseNext: Boolean): List<String> = when (key) {
        RemoteKey.POWER -> listOf("TvPower", "Power")
        RemoteKey.POWER_ON -> listOf("WakeUp")
        RemoteKey.POWER_OFF -> listOf("PowerOff")
        RemoteKey.UP -> listOf("Up")
        RemoteKey.DOWN -> listOf("Down")
        RemoteKey.LEFT -> listOf("Left")
        RemoteKey.RIGHT -> listOf("Right")
        RemoteKey.OK, RemoteKey.ENTER -> listOf("Confirm")
        RemoteKey.BACK -> listOf("Return")
        RemoteKey.HOME -> listOf("Home")
        RemoteKey.MENU -> listOf("Options", "ActionMenu")
        RemoteKey.SETTINGS -> listOf("ActionMenu", "Options")
        RemoteKey.PLAY -> listOf("Play")
        RemoteKey.PAUSE -> listOf("Pause")
        RemoteKey.PLAY_PAUSE -> listOf(if (pauseNext) "Pause" else "Play")
        RemoteKey.STOP -> listOf("Stop")
        RemoteKey.FAST_FORWARD -> listOf("Forward")
        RemoteKey.REWIND -> listOf("Rewind")
        RemoteKey.NEXT -> listOf("Next")
        RemoteKey.PREVIOUS -> listOf("Prev")
        RemoteKey.VOLUME_UP -> listOf("VolumeUp")
        RemoteKey.VOLUME_DOWN -> listOf("VolumeDown")
        RemoteKey.MUTE -> listOf("Mute")
        RemoteKey.CHANNEL_UP -> listOf("ChannelUp")
        RemoteKey.CHANNEL_DOWN -> listOf("ChannelDown")
        RemoteKey.INPUT -> listOf("Input")
        RemoteKey.INFO -> listOf("Display")
        RemoteKey.GUIDE -> listOf("GGuide", "Guide")
        RemoteKey.CAPTIONS -> listOf("SubTitle", "ClosedCaption")
        RemoteKey.DIGIT_0 -> listOf("Num0")
        RemoteKey.DIGIT_1 -> listOf("Num1")
        RemoteKey.DIGIT_2 -> listOf("Num2")
        RemoteKey.DIGIT_3 -> listOf("Num3")
        RemoteKey.DIGIT_4 -> listOf("Num4")
        RemoteKey.DIGIT_5 -> listOf("Num5")
        RemoteKey.DIGIT_6 -> listOf("Num6")
        RemoteKey.DIGIT_7 -> listOf("Num7")
        RemoteKey.DIGIT_8 -> listOf("Num8")
        RemoteKey.DIGIT_9 -> listOf("Num9")
        RemoteKey.RED -> listOf("Red")
        RemoteKey.GREEN -> listOf("Green")
        RemoteKey.YELLOW -> listOf("Yellow")
        RemoteKey.BLUE -> listOf("Blue")
        RemoteKey.DEL, RemoteKey.SEARCH, RemoteKey.ASSISTANT -> emptyList()
    }

    private fun encode(codeSet: Int, category: Int, command: Int): String {
        val bytes = ByteArray(13)
        bytes[3] = codeSet.toByte()
        bytes[7] = category.toByte()
        bytes[11] = command.toByte()
        bytes[12] = 0x03
        return Base64.getEncoder().encodeToString(bytes)
    }
}
