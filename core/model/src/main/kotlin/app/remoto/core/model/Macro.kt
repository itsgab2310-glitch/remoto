package app.remoto.core.model

/**
 * A scene: an ordered list of [steps] run on one TV in a single tap ("Serata film": turn on, wait, open Netflix,
 * volume 20).
 *
 * @property id stable, app-generated identifier (UUID string). System surfaces (widget, Quick Settings tile,
 *   shortcuts, notification) refer to a macro by this id.
 * @property iconKey key of the icon the user picked (see the app's `MacroIcon`); unknown keys fall back to a default.
 * @property deviceId the TV the macro targets; `null` means "the currently selected TV".
 */
data class Macro(
    val id: String,
    val name: String,
    val iconKey: String = DEFAULT_ICON,
    val deviceId: String? = null,
    val steps: List<MacroStep> = emptyList(),
) {
    companion object {
        const val DEFAULT_ICON = "play"
        /** Upper bound for steps in one macro (runaway protection; also enforced on import). */
        const val MAX_STEPS = 50
        const val MAX_NAME_LENGTH = 40
    }
}

/** One action of a [Macro]. */
sealed interface MacroStep {
    /** Wakes the TV (Wake-on-LAN + protocol power-on) and waits until it is connected. */
    data object PowerOn : MacroStep

    /** Turns the TV off (`POWER_OFF`, falling back to the `POWER` toggle). */
    data object PowerOff : MacroStep

    /** Presses [key] [repeat] times. */
    data class Key(val key: RemoteKey, val repeat: Int = 1) : MacroStep {
        init {
            require(repeat in 1..MAX_REPEAT) { "repeat must be within 1..$MAX_REPEAT" }
        }
    }

    data class LaunchApp(val app: KnownApp) : MacroStep

    /** Absolute volume [level] (0..100); stepped with volume keys when the TV cannot set it directly. */
    data class SetVolume(val level: Int) : MacroStep {
        init {
            require(level in 0..100) { "level must be within 0..100" }
        }
    }

    /** Pauses for [ms] milliseconds (≤ [MAX_WAIT_MS]). */
    data class Wait(val ms: Long) : MacroStep {
        init {
            require(ms in 0..MAX_WAIT_MS) { "ms must be within 0..$MAX_WAIT_MS" }
        }
    }

    /** Types [text] into the focused field on the TV. */
    data class Text(val text: String) : MacroStep {
        init {
            require(text.isNotEmpty() && text.length <= MAX_TEXT) { "text must be 1..$MAX_TEXT chars" }
        }
    }

    companion object {
        const val MAX_REPEAT = 50
        const val MAX_WAIT_MS = 60_000L
        const val MAX_TEXT = 200

        /** `DIGIT_0`..`DIGIT_9` key for [digit], or `null` for anything else. */
        fun digitKey(digit: Char): RemoteKey? =
            if (digit in '0'..'9') RemoteKey.valueOf("DIGIT_$digit") else null
    }
}

/** A tile of the favorites grid on the remote. */
sealed interface Favorite {
    /** Stable id (UUID string), used for reordering and removal. */
    val id: String

    data class App(override val id: String, val app: KnownApp) : Favorite

    /**
     * A TV channel: [number] is typed digit by digit, then OK when [sendOk] (some TVs wait for it).
     *
     * @property number digits only, 1..4 characters.
     */
    data class Channel(override val id: String, val name: String, val number: String, val sendOk: Boolean = true) : Favorite {
        init {
            require(number.isNotEmpty() && number.length <= 4 && number.all { it in '0'..'9' }) { "number must be 1-4 digits" }
        }

        /** Keys to send for this channel, digits first. */
        fun keys(): List<RemoteKey> = number.mapNotNull(MacroStep::digitKey) + if (sendOk) listOf(RemoteKey.OK) else emptyList()
    }

    companion object {
        const val MAX_FAVORITES = 40
    }
}
