package app.remoto.feature.remote

import app.remoto.core.model.TvCapability
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.truncate

/** What one-finger gestures on the touchpad do. */
enum class TouchpadMode { ARROWS, POINTER }

/**
 * How the touchpad presents itself for a TV.
 *
 * @property showModeToggle "Frecce / Puntatore" switch, only when the TV has [TvCapability.POINTER].
 * @property showPointerUnsupportedHint short "use the arrows" note when the TV is known (connected) but has no pointer.
 * @property mode the mode actually in use (a remembered POINTER falls back to ARROWS on a TV without it).
 */
data class TouchpadModeUi(
    val showModeToggle: Boolean,
    val showPointerUnsupportedHint: Boolean,
    val mode: TouchpadMode,
)

/** Pure decision used by the touchpad: [capabilities] empty = TV not connected yet (show neither toggle nor hint). */
fun touchpadModeUi(capabilities: Set<TvCapability>, remembered: TouchpadMode): TouchpadModeUi {
    val pointer = TvCapability.POINTER in capabilities
    return TouchpadModeUi(
        showModeToggle = pointer,
        showPointerUnsupportedHint = !pointer && capabilities.isNotEmpty(),
        mode = if (pointer) remembered else TouchpadMode.ARROWS,
    )
}

/** Tuning of pointer mode. Distances are in dp of finger travel, speeds in dp/ms. */
internal object PointerTuning {
    /** TV pixels per dp at slow speed (precise) and at fast speed (cross the screen in one swipe). */
    const val MIN_GAIN = 1.4f
    const val MAX_GAIN = 5f
    const val SLOW_DP_PER_MS = 0.15f
    const val FAST_DP_PER_MS = 1.6f

    /** At most one move every this long (~40 per second). */
    const val MOVE_THROTTLE_MS = 24L

    /** TV pixels of scroll per dp of two-finger travel, and at most one scroll every this long. */
    const val SCROLL_GAIN = 3f
    const val SCROLL_THROTTLE_MS = 120L

    /** TalkBack directional actions move the cursor this many TV pixels; scroll actions scroll this much. */
    const val ACCESSIBLE_STEP_PX = 60
    const val ACCESSIBLE_SCROLL_PX = 240
}

/**
 * Turns finger moves (dp) into TV cursor moves (integer pixels): speed-dependent gain (pointer acceleration),
 * fractional remainders carried over so slow drags still move, and at most one emission per [throttleMs] (the
 * deltas in between add up).
 */
internal class PointerAccelerator(
    private val minGain: Float = PointerTuning.MIN_GAIN,
    private val maxGain: Float = PointerTuning.MAX_GAIN,
    private val slowSpeed: Float = PointerTuning.SLOW_DP_PER_MS,
    private val fastSpeed: Float = PointerTuning.FAST_DP_PER_MS,
    private val throttleMs: Long = PointerTuning.MOVE_THROTTLE_MS,
) {
    private var fx = 0f
    private var fy = 0f
    private var lastTime: Long? = null
    private var lastEmitAt: Long? = null

    /** Gain for a finger speed in dp/ms: [minGain] below [slowSpeed], [maxGain] above [fastSpeed], linear between. */
    fun gain(speed: Float): Float {
        val t = ((speed - slowSpeed) / (fastSpeed - slowSpeed)).coerceIn(0f, 1f)
        return minGain + (maxGain - minGain) * t
    }

    /** Feeds a finger move of ([dxDp], [dyDp]) at [time] ms; returns the integer TV move to send now, if any. */
    fun onMove(dxDp: Float, dyDp: Float, time: Long): Pair<Int, Int>? {
        val elapsed = lastTime?.let { (time - it).coerceAtLeast(1L) } ?: 16L
        lastTime = time
        val g = gain(hypot(dxDp, dyDp) / elapsed)
        fx += dxDp * g
        fy += dyDp * g
        val last = lastEmitAt
        if (last != null && time - last < throttleMs) return null
        return take()?.also { lastEmitAt = time }
    }

    /** Whatever whole pixels are pending (e.g. when the finger lifts), `null` when none. */
    fun flush(): Pair<Int, Int>? = take()

    /** Forgets the gesture (new finger down). */
    fun reset() {
        fx = 0f
        fy = 0f
        lastTime = null
        lastEmitAt = null
    }

    private fun take(): Pair<Int, Int>? {
        val x = truncate(fx).toInt()
        val y = truncate(fy).toInt()
        if (x == 0 && y == 0) return null
        fx -= x
        fy -= y
        return x to y
    }
}

/**
 * Two-finger scroll in pointer mode: content follows the fingers (fingers up = page scrolls down, like a laptop
 * touchpad with natural scrolling). Emits at most every [throttleMs].
 */
internal class ScrollAccumulator(
    private val gain: Float = PointerTuning.SCROLL_GAIN,
    private val throttleMs: Long = PointerTuning.SCROLL_THROTTLE_MS,
) {
    private var sx = 0f
    private var sy = 0f
    private var lastEmitAt: Long? = null

    fun onMove(dxDp: Float, dyDp: Float, time: Long): Pair<Int, Int>? {
        sx -= dxDp * gain
        sy -= dyDp * gain
        val last = lastEmitAt
        if (last != null && time - last < throttleMs) return null
        val x = truncate(sx).toInt()
        val y = truncate(sy).toInt()
        if (abs(x) < 1 && abs(y) < 1) return null
        sx -= x
        sy -= y
        lastEmitAt = time
        return x to y
    }
}

/** The number typed on the keypad, shown at the top of the sheet. */
internal object KeypadBuffer {
    /** Longest number shown (channel numbers have at most 4 digits). */
    const val MAX_DIGITS = 4

    /** Auto-clear after this long without a key. */
    const val CLEAR_AFTER_MS = 2_500L

    fun append(current: String, digit: Int): String {
        require(digit in 0..9)
        return (current + digit).takeLast(MAX_DIGITS)
    }
}
