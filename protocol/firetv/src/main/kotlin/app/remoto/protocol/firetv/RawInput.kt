package app.remoto.protocol.firetv

import app.remoto.core.model.RemoteKey

/*
 * Fast key injection: instead of `input keyevent` (an app_process/JVM tool that takes ~0.5–1.5 s to start on Fire OS),
 * key presses are written as raw Linux input events with `sendevent` (a tiny native toolbox binary, a few ms) to the
 * /dev/input/eventN node of an input device the TV already has — normally its own remote. The shell user is in the
 * `input` group, so it may write those nodes.
 *
 * Android then handles the event exactly like a press on that device: the kernel drops codes the device does not
 * declare, and InputReader translates the scan code through the device's key layout (.kl) file. So the probe
 * ([InputProbe]) lists the devices with `getevent -i`, picks one that declares the D-pad, reads the .kl file Android
 * uses for it, and keeps, for each RemoteKey, a scan code that the device declares AND that its layout maps to the
 * same Android key `input keyevent` would inject. Keys without such a scan code keep using `input keyevent`.
 */

/** One `/dev/input/event*` device as listed by `getevent -i` (or `-p`, `-lp`). */
internal data class InputDeviceInfo(
    val path: String,
    val name: String,
    val bus: Int? = null,
    val vendor: Int? = null,
    val product: Int? = null,
    val version: Int? = null,
    /** Event types the device declares (EV_KEY = 1, EV_REL = 2, EV_ABS = 3, …). */
    val eventTypes: Set<Int> = emptySet(),
    /** EV_KEY codes the device declares (Linux `KEY_*`/`BTN_*`); the kernel drops any other code. */
    val keys: Set<Int> = emptySet(),
)

/** Parser of `getevent` device listings. */
internal object Getevent {
    /**
     * Lists every input device with its ids and declared events. `-i` prints all info and exits (it does not wait
     * for events); `timeout` (toybox, when present) is only a guard so a misbehaving `getevent` can never stall the
     * connection.
     */
    const val COMMAND =
        "if command -v timeout >/dev/null 2>&1; then timeout 5 getevent -i; else getevent -i; fi 2>&1 </dev/null"

    private const val EV_KEY = 1
    private val ADD_DEVICE = Regex("""^add device \d+:\s*(\S+)\s*$""")
    private val NAME = Regex("""^\s*name:\s*"(.*)"\s*$""")
    private val ID = Regex("""^\s*(bus|vendor|product|version)\s*:?\s+([0-9a-fA-F]{4})\s*$""")
    private val EVENT_TYPE = Regex("""^\s*([A-Z]+)\s*\(([0-9a-fA-F]{4})\):(.*)$""")
    private val HEX_CODE = Regex("[0-9a-fA-F]{4}")
    private val WHITESPACE = Regex("\\s+")

    /** Parses `getevent -i`/`-p` output, with numeric codes or `-l` labels. Unparseable lines are ignored. */
    fun parse(output: String): List<InputDeviceInfo> {
        val devices = mutableListOf<InputDeviceInfo>()
        var current: Builder? = null
        for (rawLine in output.lineSequence()) {
            val line = rawLine.trimEnd('\r')
            val added = ADD_DEVICE.find(line)
            if (added != null) {
                current?.let { devices += it.build() }
                current = Builder(added.groupValues[1])
                continue
            }
            current?.accept(line)
        }
        current?.let { devices += it.build() }
        return devices
    }

    private class Builder(val path: String) {
        var name = ""
        val ids = mutableMapOf<String, Int>()
        val eventTypes = mutableSetOf<Int>()
        val keys = mutableSetOf<Int>()
        var inEvents = false
        var eventType: Int? = null

        fun accept(line: String) {
            val trimmed = line.trim()
            when {
                trimmed == "events:" -> inEvents = true
                trimmed.startsWith("input props:") -> {
                    inEvents = false
                    eventType = null
                }
                !inEvents -> {
                    NAME.find(line)?.let { name = it.groupValues[1] }
                    ID.find(line)?.let { ids[it.groupValues[1]] = it.groupValues[2].toInt(16) }
                }
                else -> {
                    val typed = EVENT_TYPE.find(line)
                    val codes = if (typed != null) {
                        eventType = typed.groupValues[2].toInt(16).also { eventTypes += it }
                        typed.groupValues[3]
                    } else {
                        line
                    }
                    if (eventType == EV_KEY) keys += codes.trim().split(WHITESPACE).mapNotNull(::keyCode)
                }
            }
        }

        fun build() = InputDeviceInfo(
            path = path,
            name = name,
            bus = ids["bus"],
            vendor = ids["vendor"],
            product = ids["product"],
            version = ids["version"],
            eventTypes = eventTypes.toSet(),
            keys = keys.toSet(),
        )
    }

    fun keyCode(token: String): Int? = when {
        HEX_CODE.matches(token) -> token.toInt(16)
        else -> LinuxKeys.CODES[token]
    }
}

/** Linux input key codes (`linux/input-event-codes.h`) used here, by name (as printed by `getevent -l`). */
internal object LinuxKeys {
    const val KEY_ENTER = 28
    const val KEY_UP = 103
    const val KEY_LEFT = 105
    const val KEY_RIGHT = 106
    const val KEY_DOWN = 108
    const val KEY_OK = 352
    const val KEY_SELECT = 353

    val CODES: Map<String, Int> = mapOf(
        "KEY_ESC" to 1, "KEY_1" to 2, "KEY_2" to 3, "KEY_3" to 4, "KEY_4" to 5, "KEY_5" to 6, "KEY_6" to 7,
        "KEY_7" to 8, "KEY_8" to 9, "KEY_9" to 10, "KEY_0" to 11, "KEY_BACKSPACE" to 14, "KEY_TAB" to 15,
        "KEY_Q" to 16, "KEY_ENTER" to KEY_ENTER, "KEY_A" to 30, "KEY_SPACE" to 57, "KEY_F1" to 59,
        "KEY_HOME" to 102, "KEY_UP" to KEY_UP, "KEY_LEFT" to KEY_LEFT, "KEY_RIGHT" to KEY_RIGHT,
        "KEY_DOWN" to KEY_DOWN, "KEY_DELETE" to 111, "KEY_MUTE" to 113, "KEY_VOLUMEDOWN" to 114,
        "KEY_VOLUMEUP" to 115, "KEY_POWER" to 116, "KEY_MENU" to 139, "KEY_SETUP" to 141, "KEY_SLEEP" to 142,
        "KEY_WAKEUP" to 143, "KEY_BACK" to 158, "KEY_NEXTSONG" to 163, "KEY_PLAYPAUSE" to 164,
        "KEY_PREVIOUSSONG" to 165, "KEY_STOPCD" to 166, "KEY_REWIND" to 168, "KEY_HOMEPAGE" to 172,
        "KEY_PLAYCD" to 200, "KEY_PAUSECD" to 201, "KEY_PLAY" to 207, "KEY_FASTFORWARD" to 208, "KEY_SEARCH" to 217,
        "BTN_LEFT" to 0x110, "BTN_RIGHT" to 0x111, "BTN_TOUCH" to 0x14a, "BTN_TOOL_FINGER" to 0x145,
        "KEY_OK" to KEY_OK, "KEY_SELECT" to KEY_SELECT, "KEY_INFO" to 358, "KEY_PROGRAM" to 362, "KEY_EPG" to 365,
        "KEY_SUBTITLE" to 370, "KEY_TV" to 377, "KEY_RED" to 398, "KEY_GREEN" to 399, "KEY_YELLOW" to 400,
        "KEY_BLUE" to 401, "KEY_CHANNELUP" to 402, "KEY_CHANNELDOWN" to 403, "KEY_VOICECOMMAND" to 0x246,
        "KEY_ASSISTANT" to 0x247,
    )
}

/**
 * An Android key layout (`.kl`) file: `key <scanCode> <ANDROID_KEY> [FLAGS…]` lines. `key usage …` (HID usage
 * mappings, which `sendevent` cannot trigger without `MSC_SCAN`), `axis`, `led`, `sensor` lines and comments are
 * ignored.
 */
internal class KeyLayout(val entries: List<Entry>) {
    data class Entry(val scanCode: Int, val label: String, val flags: List<String>)

    /** Scan codes producing [label], in file order; `FUNCTION` mappings (need the Fn modifier) are skipped. */
    fun scanCodesFor(label: String): List<Int> =
        entries.filter { it.label == label && "FUNCTION" !in it.flags }.map { it.scanCode }

    companion object {
        fun parse(text: String): KeyLayout = KeyLayout(
            text.lineSequence().mapNotNull { line ->
                val tokens = line.substringBefore('#').trim().split(Regex("\\s+"))
                if (tokens.size < 3 || tokens[0] != "key" || tokens[1] == "usage") return@mapNotNull null
                val scan = tokens[1].let { if (it.startsWith("0x")) it.drop(2).toIntOrNull(16) else it.toIntOrNull() }
                scan?.let { Entry(it, tokens[2], tokens.drop(3)) }
            }.toList(),
        )

        /**
         * The part of AOSP's `Generic.kl` this adapter can use, for the (unlikely) case where no layout file is
         * readable: Android then falls back to Generic.kl too.
         */
        val GENERIC: KeyLayout = parse(
            """
            key 2 1
            key 3 2
            key 4 3
            key 5 4
            key 6 5
            key 7 6
            key 8 7
            key 9 8
            key 10 9
            key 11 0
            key 14 DEL
            key 28 ENTER
            key 103 DPAD_UP
            key 105 DPAD_LEFT
            key 106 DPAD_RIGHT
            key 108 DPAD_DOWN
            key 113 VOLUME_MUTE
            key 114 VOLUME_DOWN
            key 115 VOLUME_UP
            key 139 MENU
            key 158 BACK
            key 163 MEDIA_NEXT
            key 164 MEDIA_PLAY_PAUSE
            key 165 MEDIA_PREVIOUS
            key 166 MEDIA_STOP
            key 168 MEDIA_REWIND
            key 172 HOME
            key 200 MEDIA_PLAY
            key 201 MEDIA_PAUSE
            key 208 MEDIA_FAST_FORWARD
            key 217 SEARCH
            key 352 DPAD_CENTER
            key 353 DPAD_CENTER
            key 398 PROG_RED
            key 399 PROG_GREEN
            key 400 PROG_YELLOW
            key 401 PROG_BLUE
            key 402 CHANNEL_UP
            key 403 CHANNEL_DOWN
            """.trimIndent(),
        )
    }
}

/** The device chosen for `sendevent` and the scan code of each key it can inject. */
internal data class RawInputDevice(
    val device: InputDeviceInfo,
    /** The .kl file the scan codes were resolved through; `null` when the built-in Generic subset was used. */
    val layoutFile: String?,
    val scanCodes: Map<RemoteKey, Int>,
)

/** Device ranking, probe script and key resolution for [RawInputDevice]. */
internal object InputProbe {
    /** Keys a device must be able to inject to be worth using: the D-pad and OK. */
    val ESSENTIAL_KEYS = setOf(RemoteKey.UP, RemoteKey.DOWN, RemoteKey.LEFT, RemoteKey.RIGHT, RemoteKey.OK)

    /**
     * Keys always sent with `input keyevent`: waking/sleeping the TV through `input` is the reliable path (the
     * injected KeyEvent carries the policy flags that wake the device) and their latency does not matter.
     */
    val KEYEVENT_ONLY = setOf(RemoteKey.POWER, RemoteKey.POWER_ON, RemoteKey.POWER_OFF)

    /** Candidates whose key layout is fetched (in one round trip). */
    const val MAX_CANDIDATES = 3

    const val DEVICE_MARKER = "remoto:dev "
    const val WRITABLE_MARKER = "remoto:writable"
    const val LAYOUT_MARKER = "remoto:kl "

    private val DEVICE_PATH = Regex("/dev/input/event\\d{1,4}")
    private val ARROWS = setOf(LinuxKeys.KEY_UP, LinuxKeys.KEY_DOWN, LinuxKeys.KEY_LEFT, LinuxKeys.KEY_RIGHT)
    private val SELECT_KEYS = setOf(LinuxKeys.KEY_ENTER, LinuxKeys.KEY_OK, LinuxKeys.KEY_SELECT)
    private val LAYOUT_ROOTS = listOf("/odm", "/vendor", "/system", "/product", "/data/system/devices")
    /** Name hints, matched as whole words (or substrings when longer than 3 letters). */
    private val REMOTE_NAMES = listOf("remote", "ar", "rc", "amazon", "fire")
    private val KEYBOARD_NAMES = listOf("keyboard", "keypad", "cec", "ir", "kbd")
    private val AVOIDED_NAMES = listOf("touch", "tpd", "sensor", "mouse", "gyro", "accel", "finger", "pen", "stylus", "jack")
    private val NAME_WORD = Regex("[a-z0-9]+")

    /**
     * Devices that can produce the D-pad (all four arrows plus ENTER/OK/SELECT) at a safe-looking node, best first:
     * remote-like names, then keyboard-like ones, then others, touch/pointer/sensor devices last; ties broken by the
     * number of TV keys declared.
     */
    fun rank(devices: List<InputDeviceInfo>): List<InputDeviceInfo> = devices
        .filter { DEVICE_PATH.matches(it.path) && it.keys.containsAll(ARROWS) && it.keys.any { k -> k in SELECT_KEYS } }
        .sortedWith(compareByDescending<InputDeviceInfo> { score(it) }.thenBy { it.path })

    internal fun score(device: InputDeviceInfo): Int {
        val name = device.name.lowercase()
        val words = NAME_WORD.findAll(name).map { it.value }.toSet()
        fun mentions(hints: List<String>) = hints.any { hint -> hint in words || (hint.length > 3 && hint in name) }
        var score = when {
            mentions(REMOTE_NAMES) -> 200
            mentions(KEYBOARD_NAMES) -> 100
            else -> 0
        }
        if (mentions(AVOIDED_NAMES)) score -= 300
        if (3 in device.eventTypes) score -= 50 // EV_ABS: touchscreen, joystick
        if (2 in device.eventTypes) score -= 20 // EV_REL: mouse / air mouse
        score += KeyLayout.GENERIC.entries.map { it.scanCode }.distinct().count { it in device.keys }
        return score
    }

    /** Key layout files Android would look for, in its search order (first readable wins). */
    fun layoutCandidates(device: InputDeviceInfo): List<String> {
        val names = mutableListOf<String>()
        val vendor = device.vendor ?: 0
        val product = device.product ?: 0
        if (vendor != 0 && product != 0) {
            val version = device.version ?: 0
            if (version != 0) names += "Vendor_%04x_Product_%04x_Version_%04x".format(vendor, product, version)
            names += "Vendor_%04x_Product_%04x".format(vendor, product)
        }
        // AOSP canonicalizes the device name: every character but [A-Za-z0-9_-] becomes '_'.
        val canonical = device.name.map { if (it.isAsciiLetterOrDigit() || it == '-' || it == '_') it else '_' }
            .joinToString("")
        if (canonical.isNotEmpty()) names += canonical
        names += "Generic"
        return names.distinct().flatMap { name -> LAYOUT_ROOTS.map { root -> "$root/usr/keylayout/$name.kl" } }
    }

    /**
     * One shell script checking, for each candidate: that it accepts an injected event (`test -w`, then a lone
     * SYN_REPORT through `sendevent`, which Android ignores — this also catches SELinux denials), and printing the
     * key layout Android uses for it.
     */
    fun probeScript(candidates: List<InputDeviceInfo>): String = candidates.joinToString("; ") { device ->
        require(DEVICE_PATH.matches(device.path)) { "Unexpected device path ${device.path}" }
        val path = device.path
        val layouts = layoutCandidates(device).joinToString(" ", transform = ShellCommands::quote)
        "echo $DEVICE_MARKER$path; " +
            "if test -w $path && sendevent $path 0 0 0 2>/dev/null; then echo $WRITABLE_MARKER; fi; " +
            "for f in $layouts; do if test -r \"\$f\"; then echo \"$LAYOUT_MARKER\$f\"; cat \"\$f\"; echo; break; fi; done"
    }

    data class ProbeResult(val writable: Boolean, val layoutFile: String?, val layout: KeyLayout?)

    /** Parses the output of [probeScript], by device path. */
    fun parseProbe(output: String): Map<String, ProbeResult> {
        val results = mutableMapOf<String, ProbeResult>()
        var path: String? = null
        var writable = false
        var layoutFile: String? = null
        val layoutText = StringBuilder()

        fun finish() {
            val device = path ?: return
            results[device] = ProbeResult(writable, layoutFile, layoutFile?.let { KeyLayout.parse(layoutText.toString()) })
        }

        for (rawLine in output.lineSequence()) {
            val line = rawLine.trimEnd('\r')
            when {
                line.startsWith(DEVICE_MARKER) -> {
                    finish()
                    path = line.removePrefix(DEVICE_MARKER).trim()
                    writable = false
                    layoutFile = null
                    layoutText.clear()
                }
                line == WRITABLE_MARKER -> writable = true
                line.startsWith(LAYOUT_MARKER) && layoutFile == null -> layoutFile = line.removePrefix(LAYOUT_MARKER)
                layoutFile != null -> layoutText.append(line).append('\n')
            }
        }
        finish()
        return results
    }

    /**
     * For each key (but [KEYEVENT_ONLY]), the first scan code [layout] maps to the same Android key as
     * `input keyevent` would inject and that [device] declares.
     */
    fun resolve(device: InputDeviceInfo, layout: KeyLayout): Map<RemoteKey, Int> =
        RemoteKey.entries.filter { it !in KEYEVENT_ONLY }.mapNotNull { key ->
            layout.scanCodesFor(key.androidKeyLabel).firstOrNull { it in device.keys }?.let { key to it }
        }.toMap()

    /**
     * The best writable candidate (in [rank] order) whose layout resolves all [ESSENTIAL_KEYS]; `null` if none.
     * [candidates] must be in rank order.
     */
    fun choose(candidates: List<InputDeviceInfo>, probes: Map<String, ProbeResult>): RawInputDevice? =
        candidates.firstNotNullOfOrNull { device ->
            val probe = probes[device.path]?.takeIf { it.writable } ?: return@firstNotNullOfOrNull null
            val layout = probe.layout ?: KeyLayout.GENERIC
            val codes = resolve(device, layout)
            if (codes.keys.containsAll(ESSENTIAL_KEYS)) RawInputDevice(device, probe.layoutFile, codes) else null
        }

    private fun Char.isAsciiLetterOrDigit() = this in 'a'..'z' || this in 'A'..'Z' || this in '0'..'9'
}

/**
 * Shell lines injecting raw key events with `sendevent` (EV_KEY = 1, EV_SYN/SYN_REPORT = 0 0 0).
 *
 * Every line falls back by itself: if `sendevent` fails (the device node vanished, e.g. a Bluetooth remote that
 * disconnected, or writing was denied), it prints [RAW_FAILED] — so the controller re-probes — and injects the key
 * with `input keyevent` instead.
 */
internal object RawKeyCommands {
    const val RAW_FAILED = "remoto:raw-failed"

    /**
     * A held key is released on the TV by itself after this long (a background watchdog started with the press), so
     * a key can never stay stuck — kernel auto-repeat would repeat it forever — even if the app dies or the
     * connection drops between DOWN and UP.
     */
    const val HOLD_WATCHDOG_SECONDS = 15

    private val DEVICE_PATH = Regex("/dev/input/event\\d{1,4}")

    fun press(device: String, scanCode: Int, keyCode: Int): String {
        check(device, scanCode)
        return "${down(device, scanCode)}&&${up(device, scanCode)}||{ echo $RAW_FAILED;input keyevent $keyCode;}"
    }

    /** Key down, plus the release watchdog (its pid kept in a shell variable so [release] can cancel it). */
    fun hold(device: String, scanCode: Int, keyCode: Int, watchdogSeconds: Int = HOLD_WATCHDOG_SECONDS): String {
        check(device, scanCode)
        val watchdog = watchdogVariable(scanCode)
        return "${down(device, scanCode)}||{ echo $RAW_FAILED;input keyevent --longpress $keyCode;};" +
            "kill \$$watchdog 2>/dev/null;" +
            "(sleep $watchdogSeconds;${up(device, scanCode)})>/dev/null 2>&1 </dev/null & $watchdog=\$!"
    }

    /** Key up (cancelling the watchdog of [hold]). Releasing a key that is not down is ignored by the kernel. */
    fun release(device: String, scanCode: Int): String {
        check(device, scanCode)
        val watchdog = watchdogVariable(scanCode)
        return "kill \$$watchdog 2>/dev/null;unset $watchdog;${up(device, scanCode)}"
    }

    private fun down(device: String, scanCode: Int) = "sendevent $device 1 $scanCode 1&&sendevent $device 0 0 0"

    private fun up(device: String, scanCode: Int) = "sendevent $device 1 $scanCode 0&&sendevent $device 0 0 0"

    private fun watchdogVariable(scanCode: Int) = "remoto_hold_$scanCode"

    private fun check(device: String, scanCode: Int) {
        require(DEVICE_PATH.matches(device)) { "Unexpected device path $device" }
        require(scanCode in 1..0x2ff) { "Invalid scan code $scanCode" }
    }
}
