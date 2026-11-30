package app.remoto.core.input

import androidx.annotation.StringRes
import app.remoto.R
import app.remoto.core.model.RemoteKey

/** TalkBack label (`contentDescription`) of the button sending this key. */
@get:StringRes
val RemoteKey.contentDescriptionRes: Int
    get() = when (this) {
        RemoteKey.POWER -> R.string.key_power
        RemoteKey.POWER_ON -> R.string.key_power_on
        RemoteKey.POWER_OFF -> R.string.key_power_off
        RemoteKey.UP -> R.string.key_up
        RemoteKey.DOWN -> R.string.key_down
        RemoteKey.LEFT -> R.string.key_left
        RemoteKey.RIGHT -> R.string.key_right
        RemoteKey.OK -> R.string.key_ok
        RemoteKey.BACK -> R.string.key_back
        RemoteKey.HOME -> R.string.key_home
        RemoteKey.MENU -> R.string.key_menu
        RemoteKey.PLAY -> R.string.key_play
        RemoteKey.PAUSE -> R.string.key_pause
        RemoteKey.PLAY_PAUSE -> R.string.key_play_pause
        RemoteKey.STOP -> R.string.key_stop
        RemoteKey.FAST_FORWARD -> R.string.key_fast_forward
        RemoteKey.REWIND -> R.string.key_rewind
        RemoteKey.NEXT -> R.string.key_next
        RemoteKey.PREVIOUS -> R.string.key_previous
        RemoteKey.VOLUME_UP -> R.string.key_volume_up
        RemoteKey.VOLUME_DOWN -> R.string.key_volume_down
        RemoteKey.MUTE -> R.string.key_mute
        RemoteKey.CHANNEL_UP -> R.string.key_channel_up
        RemoteKey.CHANNEL_DOWN -> R.string.key_channel_down
        RemoteKey.INPUT -> R.string.key_input
        RemoteKey.INFO -> R.string.key_info
        RemoteKey.GUIDE -> R.string.key_guide
        RemoteKey.SETTINGS -> R.string.key_settings
        RemoteKey.SEARCH -> R.string.key_search
        RemoteKey.ASSISTANT -> R.string.key_assistant
        RemoteKey.CAPTIONS -> R.string.key_captions
        RemoteKey.DIGIT_0 -> R.string.key_digit_0
        RemoteKey.DIGIT_1 -> R.string.key_digit_1
        RemoteKey.DIGIT_2 -> R.string.key_digit_2
        RemoteKey.DIGIT_3 -> R.string.key_digit_3
        RemoteKey.DIGIT_4 -> R.string.key_digit_4
        RemoteKey.DIGIT_5 -> R.string.key_digit_5
        RemoteKey.DIGIT_6 -> R.string.key_digit_6
        RemoteKey.DIGIT_7 -> R.string.key_digit_7
        RemoteKey.DIGIT_8 -> R.string.key_digit_8
        RemoteKey.DIGIT_9 -> R.string.key_digit_9
        RemoteKey.RED -> R.string.key_red
        RemoteKey.GREEN -> R.string.key_green
        RemoteKey.YELLOW -> R.string.key_yellow
        RemoteKey.BLUE -> R.string.key_blue
        RemoteKey.DEL -> R.string.key_del
        RemoteKey.ENTER -> R.string.key_enter
    }
