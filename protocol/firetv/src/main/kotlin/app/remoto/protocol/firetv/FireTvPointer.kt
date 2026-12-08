package app.remoto.protocol.firetv

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/*
 * Mouse pointer on Fire OS, for the Silk / web browsers that only react to a cursor.
 *
 * Android draws its mouse cursor only for events coming from a real input device with relative axes (EV_REL): an
 * event injected with `input` (any Android version) moves no visible cursor, and `input … motionevent` (Android 10+)
 * knows only DOWN / UP / MOVE / CANCEL — no HOVER_MOVE. So:
 *
 * 1. **Raw mouse** (preferred): when `getevent -i` lists a device with EV_REL and BTN_LEFT (a paired USB/Bluetooth
 *    mouse, an air-mouse remote, a virtual mouse some firmwares expose) and the shell can write it, moves, clicks and
 *    wheel are written with `sendevent`: the real cursor moves, a few ms per command.
 * 2. **Injected** (fallback, any Fire OS): the position is tracked here on a virtual cursor (starting at the screen
 *    centre, clamped to `wm size`) without any command; a click is `input mouse tap x y` at that position and a scroll
 *    is a short `input touchscreen swipe`. **No cursor is visible** on the TV in this mode, and each `input` costs
 *    ~0.5–1 s on Fire OS (it starts a JVM).
 *
 * Every command is built from integers only (and device paths checked against `/dev/input/eventN`): nothing coming
 * from the app or the TV is ever pasted into a shell line as text.
 */

/** How pointer events reach the Fire TV on a session. */
internal sealed interface PointerPath {
    data class RawMouse(val device: String) : PointerPath
    data class Injected(val cursor: VirtualCursor) : PointerPath
}

/** A cursor position kept on the phone side, clamped to the screen. */
internal class VirtualCursor(val width: Int, val height: Int) {
    var x: Int = width / 2
        private set
    var y: Int = height / 2
        private set

    init {
        require(width > 0 && height > 0) { "Invalid screen size ${width}x$height" }
    }

    @Synchronized
    fun moveBy(dx: Int, dy: Int) {
        x = (x + dx).coerceIn(0, width - 1)
        y = (y + dy).coerceIn(0, height - 1)
    }
}

/**
 * Sums relative moves and lets them through at most every [intervalMs]: the TV gets one command per interval with the
 * latest total instead of one per touch event (clicks flush the pending total first).
 */
internal class MoveCoalescer(private val intervalMs: Long) {
    private var dx = 0
    private var dy = 0
    private var lastFlushAt: Long? = null

    @Synchronized
    fun add(dx: Int, dy: Int) {
        this.dx += dx
        this.dy += dy
    }

    /** How long to wait at [now] before the next flush is allowed. */
    @Synchronized
    fun waitBeforeFlush(now: Long): Long = lastFlushAt?.let { max(0L, it + intervalMs - now) } ?: 0L

    /** The pending total, reset to zero; `null` when nothing moved. */
    @Synchronized
    fun take(now: Long): Pair<Int, Int>? {
        if (dx == 0 && dy == 0) return null
        val moved = dx to dy
        dx = 0
        dy = 0
        lastFlushAt = now
        return moved
    }
}

internal object PointerCommands {
    const val SCREEN_SIZE = "wm size"
    const val WRITABLE_MARKER = "remoto:mouse-writable"

    private const val EV_SYN = 0
    private const val EV_KEY = 1
    private const val EV_REL = 2
    private const val REL_X = 0
    private const val REL_Y = 1
    private const val REL_HWHEEL = 6
    private const val REL_WHEEL = 8
    private const val BTN_LEFT = 0x110
    private const val BTN_MOUSE = BTN_LEFT

    /** Pixels of scroll per wheel notch. */
    const val WHEEL_NOTCH_PX = 40

    /** Swipe duration of an injected scroll. */
    const val SWIPE_MS = 150

    private val DEVICE_PATH = Regex("/dev/input/event\\d{1,4}")
    private val SIZE = Regex("""(Physical|Override) size:\s*(\d{2,5})x(\d{2,5})""")

    /**
     * Screen size from `wm size` ("Physical size: 1920x1080", plus "Override size: …" when set, which wins because
     * input coordinates follow it). `null` when unparseable.
     */
    fun parseScreenSize(output: String): Pair<Int, Int>? {
        val sizes = SIZE.findAll(output).associate { it.groupValues[1] to (it.groupValues[2].toInt() to it.groupValues[3].toInt()) }
        return (sizes["Override"] ?: sizes["Physical"])?.takeIf { (w, h) -> w > 0 && h > 0 }
    }

    /** First device that looks like a mouse: relative axes and a left button. */
    fun findMouse(devices: List<InputDeviceInfo>): InputDeviceInfo? =
        devices.firstOrNull { EV_REL in it.eventTypes && BTN_MOUSE in it.keys && DEVICE_PATH.matches(it.path) }

    /** Prints [WRITABLE_MARKER] when the shell may write [device] (a SYN_REPORT is harmless). */
    fun writableProbe(device: String): String {
        checkDevice(device)
        return "if test -w $device && sendevent $device 0 0 0 2>/dev/null; then echo $WRITABLE_MARKER; fi"
    }

    fun rawMove(device: String, dx: Int, dy: Int): String {
        checkDevice(device)
        val parts = buildList {
            if (dx != 0) add("sendevent $device $EV_REL $REL_X $dx")
            if (dy != 0) add("sendevent $device $EV_REL $REL_Y $dy")
            add(syn(device))
        }
        return parts.joinToString(";")
    }

    fun rawClick(device: String): String {
        checkDevice(device)
        return "sendevent $device $EV_KEY $BTN_LEFT 1;${syn(device)};sendevent $device $EV_KEY $BTN_LEFT 0;${syn(device)}"
    }

    /** Wheel notches for a scroll of ([dx], [dy]) px (positive dy = page down = wheel towards the user = negative). */
    fun rawScroll(device: String, dx: Int, dy: Int): String? {
        checkDevice(device)
        val vertical = notches(dy)
        val horizontal = notches(dx)
        if (vertical == 0 && horizontal == 0) return null
        val parts = buildList {
            if (vertical != 0) add("sendevent $device $EV_REL $REL_WHEEL ${-vertical}")
            if (horizontal != 0) add("sendevent $device $EV_REL $REL_HWHEEL $horizontal")
            add(syn(device))
        }
        return parts.joinToString(";")
    }

    fun injectedTap(x: Int, y: Int): String = "input mouse tap $x $y"

    /** A short touch drag the other way of the scroll (dragging content up scrolls the page down). */
    fun injectedScroll(cursor: VirtualCursor, dx: Int, dy: Int): String? {
        if (dx == 0 && dy == 0) return null
        val x = cursor.x
        val y = cursor.y
        val toX = (x - dx.coerceIn(-cursor.width / 3, cursor.width / 3)).coerceIn(0, cursor.width - 1)
        val toY = (y - dy.coerceIn(-cursor.height / 3, cursor.height / 3)).coerceIn(0, cursor.height - 1)
        if (toX == x && toY == y) return null
        return "input touchscreen swipe $x $y $toX $toY $SWIPE_MS"
    }

    private fun notches(px: Int): Int = when {
        px == 0 -> 0
        abs(px) < WHEEL_NOTCH_PX -> if (px > 0) 1 else -1
        else -> (px.toFloat() / WHEEL_NOTCH_PX).roundToInt().coerceIn(-10, 10)
    }

    private fun syn(device: String) = "sendevent $device $EV_SYN 0 0"

    private fun checkDevice(device: String) {
        require(DEVICE_PATH.matches(device)) { "Unexpected device path $device" }
    }
}
