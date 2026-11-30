package app.remoto.protocol.firetv

import app.remoto.core.model.KnownApp
import app.remoto.core.model.PowerState
import java.text.Normalizer

/**
 * Builders for the shell command lines sent to the Fire TV and parsers for their output.
 *
 * Every value that is not a compile-time constant goes through [quote], so user text can never reach the shell
 * unquoted.
 */
internal object ShellCommands {

    /**
     * POSIX single-quoting: inside `'…'` no character is special, a `'` is written as `'\''`.
     * Safe for any input, including `$`, `` ` ``, `\`, `;`, `&`, `|` and newlines.
     */
    fun quote(argument: String): String = "'" + argument.replace("'", "'\\''") + "'"

    /** One `input keyevent` for a batch of [keyCodes] (`input` accepts several codes, injected in order). */
    fun keyEvents(keyCodes: List<Int>, longPress: Boolean): String {
        require(keyCodes.isNotEmpty())
        return buildString {
            append("input keyevent ")
            if (longPress) append("--longpress ")
            keyCodes.joinTo(this, " ")
        }
    }

    // ---- text ------------------------------------------------------------------------------------

    /**
     * Shell commands that type [text] into the focused field with `input text`.
     *
     * `input text` can only type characters of Android's virtual key map, i.e. printable ASCII; one unmappable
     * character makes the whole call type nothing. So the text is first reduced to ASCII:
     * - accents are stripped (`perché` → `perche`), typographic quotes/dashes/ellipsis become ASCII equivalents,
     * - tabs become spaces; line breaks become separate `input keyevent 66` (ENTER) presses,
     * - anything else (emoji, non-Latin scripts, `ß`, `€`, control characters) is dropped.
     *
     * `input text` turns `%s` into a space, which is how spaces are encoded here; a literal `%` followed by `s`
     * is sent as two separate calls so it is not mistaken for that escape.
     *
     * Returns an empty list when nothing is typeable.
     */
    fun inputText(text: String): List<String> {
        val steps = mutableListOf<String>()
        val chunk = StringBuilder()
        var chunkSourceLength = 0

        fun flush() {
            if (chunk.isNotEmpty()) steps += "input text " + quote(chunk.toString())
            chunk.clear()
            chunkSourceLength = 0
        }

        var previous: Char? = null
        for (char in toTypeable(text)) {
            when {
                char == '\n' -> {
                    flush()
                    steps += "input keyevent 66"
                }
                else -> {
                    if ((previous == '%' && char == 's') || chunkSourceLength == MAX_TEXT_CHUNK) flush()
                    chunk.append(if (char == ' ') "%s" else char.toString())
                    chunkSourceLength++
                }
            }
            previous = char
        }
        flush()
        return groupCommands(steps)
    }

    /** Joins steps with `&&` into command lines of at most [MAX_COMMAND_LENGTH] characters (one ADB round trip each). */
    private fun groupCommands(steps: List<String>): List<String> {
        val commands = mutableListOf<String>()
        val current = StringBuilder()
        for (step in steps) {
            if (current.isNotEmpty() && current.length + SEPARATOR.length + step.length > MAX_COMMAND_LENGTH) {
                commands += current.toString()
                current.clear()
            }
            if (current.isNotEmpty()) current.append(SEPARATOR)
            current.append(step)
        }
        if (current.isNotEmpty()) commands += current.toString()
        return commands
    }

    /** Reduces [text] to printable ASCII plus `\n` (see [inputText]). */
    internal fun toTypeable(text: String): String {
        val normalized = text.replace("\r\n", "\n").replace('\r', '\n')
        return buildString {
            for (char in normalized) {
                val replacement = TYPOGRAPHIC[char]
                when {
                    replacement != null -> append(replacement)
                    char == '\n' -> append('\n')
                    char == '\t' -> append(' ')
                    char in PRINTABLE_ASCII -> append(char)
                    else -> Normalizer.normalize(char.toString(), Normalizer.Form.NFD)
                        .filter { it in PRINTABLE_ASCII }
                        .let(::append)
                }
            }
        }
    }

    // ---- apps ------------------------------------------------------------------------------------

    /** Marker printed by [launchApp] once an app started. */
    const val LAUNCHED_MARKER = "remoto:launched"

    /**
     * Starts the first installed package of [packages] through its launcher activity (`monkey`, as Fire TV
     * remotes conventionally do), trying the `LAUNCHER` then `LEANBACK_LAUNCHER` category. Prints
     * [LAUNCHED_MARKER] on success.
     */
    fun launchApp(packages: List<String>): String {
        require(packages.isNotEmpty() && packages.all { PACKAGE_NAME.matches(it) }) { "Invalid packages: $packages" }
        val list = packages.joinToString(" ", transform = ::quote)
        return "for p in $list; do for c in LAUNCHER LEANBACK_LAUNCHER; do " +
            "monkey -p \"\$p\" -c android.intent.category.\$c 1 2>&1 | grep -q 'Events injected' && " +
            "{ echo $LAUNCHED_MARKER; exit 0; }; done; done; echo remoto:not_installed"
    }

    // ---- power -----------------------------------------------------------------------------------

    /**
     * Reads the power manager's wakefulness. Falls back to the full dump when `grep` is missing (very old Fire OS).
     */
    const val POWER_STATE = "dumpsys power | grep -E 'mWakefulness=|Display Power: state=' || dumpsys power"

    /**
     * Parses `dumpsys power`: `mWakefulness=Awake|Dreaming` (screensaver) → [PowerState.ON],
     * `Asleep|Dozing` → [PowerState.STANDBY]; otherwise `Display Power: state=ON|OFF`; else [PowerState.UNKNOWN].
     */
    fun parsePowerState(dumpsys: String): PowerState {
        WAKEFULNESS.find(dumpsys)?.let { match ->
            when (match.groupValues[1].lowercase()) {
                "awake", "dreaming" -> return PowerState.ON
                "asleep", "dozing" -> return PowerState.STANDBY
            }
        }
        return when (DISPLAY_POWER.find(dumpsys)?.groupValues?.get(1)?.uppercase()) {
            "ON" -> PowerState.ON
            "OFF", "DOZE", "DOZE_SUSPEND" -> PowerState.STANDBY
            else -> PowerState.UNKNOWN
        }
    }

    private const val SEPARATOR = " && "
    private const val MAX_TEXT_CHUNK = 200
    private const val MAX_COMMAND_LENGTH = 1500
    private val PRINTABLE_ASCII = ' '..'~'
    private val PACKAGE_NAME = Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+")
    private val WAKEFULNESS = Regex("mWakefulness=(\\w+)")
    private val DISPLAY_POWER = Regex("Display Power: state=(\\w+)")
    private val TYPOGRAPHIC = mapOf(
        '‘' to "'", '’' to "'", '‚' to "'", '′' to "'",
        '“' to "\"", '”' to "\"", '„' to "\"", '«' to "\"", '»' to "\"",
        '–' to "-", '—' to "-", '−' to "-",
        '…' to "...", ' ' to " ", ' ' to " ", ' ' to " ",
    )
}

/**
 * Fire TV package names per [KnownApp], most likely first; [KnownApp.androidPackage] is always the last fallback.
 * Fire OS ships its own builds of some apps (YouTube, Prime Video) under Amazon package names.
 */
internal val KnownApp.fireTvPackages: List<String>
    get() = (
        when (this) {
            KnownApp.NETFLIX -> listOf("com.netflix.ninja")
            KnownApp.YOUTUBE -> listOf("com.amazon.firetv.youtube", "com.amazon.firetv.youtube.tv")
            KnownApp.PRIME_VIDEO -> listOf("com.amazon.firebat", "com.amazon.avod")
            KnownApp.DISNEY_PLUS -> listOf("com.disney.disneyplus")
            KnownApp.RAIPLAY -> listOf("it.rainet.androidtv")
            KnownApp.SPOTIFY -> listOf("com.spotify.tv.android")
        } + androidPackage
        ).distinct()
