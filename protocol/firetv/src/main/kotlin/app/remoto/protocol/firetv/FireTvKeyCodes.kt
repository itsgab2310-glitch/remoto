package app.remoto.protocol.firetv

import app.remoto.core.model.RemoteKey

/** Android `KeyEvent.KEYCODE_*` injected with `input keyevent` for each [RemoteKey]. */
internal val RemoteKey.fireTvKeyCode: Int
    get() = when (this) {
        RemoteKey.POWER -> 26 // KEYCODE_POWER (toggles sleep)
        RemoteKey.POWER_ON -> 224 // KEYCODE_WAKEUP
        RemoteKey.POWER_OFF -> 223 // KEYCODE_SLEEP
        RemoteKey.UP -> 19 // KEYCODE_DPAD_UP
        RemoteKey.DOWN -> 20 // KEYCODE_DPAD_DOWN
        RemoteKey.LEFT -> 21 // KEYCODE_DPAD_LEFT
        RemoteKey.RIGHT -> 22 // KEYCODE_DPAD_RIGHT
        RemoteKey.OK -> 23 // KEYCODE_DPAD_CENTER
        RemoteKey.BACK -> 4 // KEYCODE_BACK
        RemoteKey.HOME -> 3 // KEYCODE_HOME
        RemoteKey.MENU -> 82 // KEYCODE_MENU (the ☰ "options" button of the Fire TV remote)
        RemoteKey.PLAY -> 126 // KEYCODE_MEDIA_PLAY
        RemoteKey.PAUSE -> 127 // KEYCODE_MEDIA_PAUSE
        RemoteKey.PLAY_PAUSE -> 85 // KEYCODE_MEDIA_PLAY_PAUSE
        RemoteKey.STOP -> 86 // KEYCODE_MEDIA_STOP
        RemoteKey.FAST_FORWARD -> 90 // KEYCODE_MEDIA_FAST_FORWARD
        RemoteKey.REWIND -> 89 // KEYCODE_MEDIA_REWIND
        RemoteKey.NEXT -> 87 // KEYCODE_MEDIA_NEXT
        RemoteKey.PREVIOUS -> 88 // KEYCODE_MEDIA_PREVIOUS
        RemoteKey.VOLUME_UP -> 24 // KEYCODE_VOLUME_UP (forwarded to the TV/AVR over HDMI-CEC when configured)
        RemoteKey.VOLUME_DOWN -> 25 // KEYCODE_VOLUME_DOWN
        RemoteKey.MUTE -> 164 // KEYCODE_VOLUME_MUTE
        RemoteKey.CHANNEL_UP -> 166 // KEYCODE_CHANNEL_UP
        RemoteKey.CHANNEL_DOWN -> 167 // KEYCODE_CHANNEL_DOWN
        RemoteKey.INPUT -> 178 // KEYCODE_TV_INPUT
        RemoteKey.INFO -> 165 // KEYCODE_INFO
        RemoteKey.GUIDE -> 172 // KEYCODE_GUIDE
        RemoteKey.SETTINGS -> 176 // KEYCODE_SETTINGS
        RemoteKey.SEARCH -> 84 // KEYCODE_SEARCH
        RemoteKey.ASSISTANT -> 219 // KEYCODE_ASSIST
        RemoteKey.CAPTIONS -> 175 // KEYCODE_CAPTIONS
        RemoteKey.DIGIT_0 -> 7 // KEYCODE_0
        RemoteKey.DIGIT_1 -> 8
        RemoteKey.DIGIT_2 -> 9
        RemoteKey.DIGIT_3 -> 10
        RemoteKey.DIGIT_4 -> 11
        RemoteKey.DIGIT_5 -> 12
        RemoteKey.DIGIT_6 -> 13
        RemoteKey.DIGIT_7 -> 14
        RemoteKey.DIGIT_8 -> 15
        RemoteKey.DIGIT_9 -> 16 // KEYCODE_9
        RemoteKey.RED -> 183 // KEYCODE_PROG_RED
        RemoteKey.GREEN -> 184 // KEYCODE_PROG_GREEN
        RemoteKey.YELLOW -> 185 // KEYCODE_PROG_YELLOW
        RemoteKey.BLUE -> 186 // KEYCODE_PROG_BLUE
        RemoteKey.DEL -> 67 // KEYCODE_DEL
        RemoteKey.ENTER -> 66 // KEYCODE_ENTER
    }

/**
 * The Android key name of [fireTvKeyCode] as written in key layout (`.kl`) files (`KEYCODE_` without the prefix),
 * used to find the scan code that produces the same Android key when injected with `sendevent`.
 */
internal val RemoteKey.androidKeyLabel: String
    get() = when (this) {
        RemoteKey.POWER -> "POWER"
        RemoteKey.POWER_ON -> "WAKEUP"
        RemoteKey.POWER_OFF -> "SLEEP"
        RemoteKey.UP -> "DPAD_UP"
        RemoteKey.DOWN -> "DPAD_DOWN"
        RemoteKey.LEFT -> "DPAD_LEFT"
        RemoteKey.RIGHT -> "DPAD_RIGHT"
        RemoteKey.OK -> "DPAD_CENTER"
        RemoteKey.BACK -> "BACK"
        RemoteKey.HOME -> "HOME"
        RemoteKey.MENU -> "MENU"
        RemoteKey.PLAY -> "MEDIA_PLAY"
        RemoteKey.PAUSE -> "MEDIA_PAUSE"
        RemoteKey.PLAY_PAUSE -> "MEDIA_PLAY_PAUSE"
        RemoteKey.STOP -> "MEDIA_STOP"
        RemoteKey.FAST_FORWARD -> "MEDIA_FAST_FORWARD"
        RemoteKey.REWIND -> "MEDIA_REWIND"
        RemoteKey.NEXT -> "MEDIA_NEXT"
        RemoteKey.PREVIOUS -> "MEDIA_PREVIOUS"
        RemoteKey.VOLUME_UP -> "VOLUME_UP"
        RemoteKey.VOLUME_DOWN -> "VOLUME_DOWN"
        RemoteKey.MUTE -> "VOLUME_MUTE" // KEYCODE_VOLUME_MUTE (164); "MUTE" in .kl files is the microphone mute (91)
        RemoteKey.CHANNEL_UP -> "CHANNEL_UP"
        RemoteKey.CHANNEL_DOWN -> "CHANNEL_DOWN"
        RemoteKey.INPUT -> "TV_INPUT"
        RemoteKey.INFO -> "INFO"
        RemoteKey.GUIDE -> "GUIDE"
        RemoteKey.SETTINGS -> "SETTINGS"
        RemoteKey.SEARCH -> "SEARCH"
        RemoteKey.ASSISTANT -> "ASSIST"
        RemoteKey.CAPTIONS -> "CAPTIONS"
        RemoteKey.DIGIT_0 -> "0"
        RemoteKey.DIGIT_1 -> "1"
        RemoteKey.DIGIT_2 -> "2"
        RemoteKey.DIGIT_3 -> "3"
        RemoteKey.DIGIT_4 -> "4"
        RemoteKey.DIGIT_5 -> "5"
        RemoteKey.DIGIT_6 -> "6"
        RemoteKey.DIGIT_7 -> "7"
        RemoteKey.DIGIT_8 -> "8"
        RemoteKey.DIGIT_9 -> "9"
        RemoteKey.RED -> "PROG_RED"
        RemoteKey.GREEN -> "PROG_GREEN"
        RemoteKey.YELLOW -> "PROG_YELLOW"
        RemoteKey.BLUE -> "PROG_BLUE"
        RemoteKey.DEL -> "DEL"
        RemoteKey.ENTER -> "ENTER"
    }
