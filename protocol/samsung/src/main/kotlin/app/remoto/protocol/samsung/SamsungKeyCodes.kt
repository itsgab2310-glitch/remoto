package app.remoto.protocol.samsung

import app.remoto.core.model.RemoteKey

/**
 * [RemoteKey] → Samsung `KEY_*` codes sent as `DataOfCmd` of a `SendRemoteKey` command.
 *
 * Power keys are not in [codes]: [RemoteKey.POWER] is `KEY_POWER` (a toggle), [RemoteKey.POWER_ON] /
 * [RemoteKey.POWER_OFF] depend on the known power state (see [powerCode]). [RemoteKey.PLAY_PAUSE] alternates
 * between `KEY_PLAY` and `KEY_PAUSE` (Tizen has no reliable toggle code) — see [SamsungController].
 */
internal object SamsungKeyCodes {
    const val POWER = "KEY_POWER"
    const val POWER_ON = "KEY_POWERON"
    const val POWER_OFF = "KEY_POWEROFF"
    const val PLAY = "KEY_PLAY"
    const val PAUSE = "KEY_PAUSE"

    val codes: Map<RemoteKey, String> = buildMap {
        put(RemoteKey.UP, "KEY_UP")
        put(RemoteKey.DOWN, "KEY_DOWN")
        put(RemoteKey.LEFT, "KEY_LEFT")
        put(RemoteKey.RIGHT, "KEY_RIGHT")
        put(RemoteKey.OK, "KEY_ENTER")
        put(RemoteKey.ENTER, "KEY_ENTER")
        put(RemoteKey.BACK, "KEY_RETURN")
        put(RemoteKey.HOME, "KEY_HOME")
        // Tizen: KEY_MENU opens the settings menu, KEY_TOOLS the context/options menu of the current screen.
        put(RemoteKey.MENU, "KEY_TOOLS")
        put(RemoteKey.SETTINGS, "KEY_MENU")
        put(RemoteKey.PLAY, PLAY)
        put(RemoteKey.PAUSE, PAUSE)
        put(RemoteKey.STOP, "KEY_STOP")
        put(RemoteKey.FAST_FORWARD, "KEY_FF")
        put(RemoteKey.REWIND, "KEY_REWIND")
        // Skip forward/back on the media player (legacy codes, honoured by the built-in players).
        put(RemoteKey.NEXT, "KEY_FF_")
        put(RemoteKey.PREVIOUS, "KEY_REWIND_")
        put(RemoteKey.VOLUME_UP, "KEY_VOLUP")
        put(RemoteKey.VOLUME_DOWN, "KEY_VOLDOWN")
        put(RemoteKey.MUTE, "KEY_MUTE")
        put(RemoteKey.CHANNEL_UP, "KEY_CHUP")
        put(RemoteKey.CHANNEL_DOWN, "KEY_CHDOWN")
        put(RemoteKey.INPUT, "KEY_SOURCE")
        put(RemoteKey.INFO, "KEY_INFO")
        put(RemoteKey.GUIDE, "KEY_GUIDE")
        put(RemoteKey.SEARCH, "KEY_SEARCH")
        // Voice assistant (Bixby / microphone button of the Smart Remote).
        put(RemoteKey.ASSISTANT, "KEY_BT_VOICE")
        put(RemoteKey.CAPTIONS, "KEY_CAPTION")
        put(RemoteKey.DIGIT_0, "KEY_0")
        put(RemoteKey.DIGIT_1, "KEY_1")
        put(RemoteKey.DIGIT_2, "KEY_2")
        put(RemoteKey.DIGIT_3, "KEY_3")
        put(RemoteKey.DIGIT_4, "KEY_4")
        put(RemoteKey.DIGIT_5, "KEY_5")
        put(RemoteKey.DIGIT_6, "KEY_6")
        put(RemoteKey.DIGIT_7, "KEY_7")
        put(RemoteKey.DIGIT_8, "KEY_8")
        put(RemoteKey.DIGIT_9, "KEY_9")
        put(RemoteKey.RED, "KEY_RED")
        put(RemoteKey.GREEN, "KEY_GREEN")
        put(RemoteKey.YELLOW, "KEY_YELLOW")
        // Older Samsung remotes call the fourth colour key "cyan"; Tizen accepts KEY_CYAN and KEY_BLUE.
        put(RemoteKey.BLUE, "KEY_CYAN")
    }

    /** The power keys handled outside [codes]. */
    val powerKeys: Set<RemoteKey> = setOf(RemoteKey.POWER, RemoteKey.POWER_ON, RemoteKey.POWER_OFF)

    /**
     * Keys with no known Samsung equivalent: the remote-control channel has no documented backspace code
     * (text goes through `SendInputString` instead).
     */
    val unsupported: Set<RemoteKey> = setOf(RemoteKey.DEL)
}
