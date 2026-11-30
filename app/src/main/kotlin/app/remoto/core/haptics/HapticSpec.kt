package app.remoto.core.haptics

import kotlin.math.roundToInt

/** Feedback kinds, each with its own feel. */
enum class HapticPattern {
    /** Normal key. */
    TAP,
    /** OK / Enter. */
    CONFIRM,
    /** Power. */
    HEAVY,
    /** Each auto-repeat of a held button. */
    TICK,
}

/** Platform predefined effects (API 29+), used when the vibrator cannot vary its amplitude. */
enum class PredefinedEffect { CLICK, DOUBLE_CLICK, HEAVY_CLICK, TICK }

/** Platform-independent description of one vibration; [Haptics] turns it into a `VibrationEffect`. */
sealed interface HapticSpec {
    data object None : HapticSpec

    /** [amplitude] in 1..255, or [DEFAULT_AMPLITUDE] for the device default. */
    data class OneShot(val durationMs: Long, val amplitude: Int) : HapticSpec

    data class Waveform(val timingsMs: List<Long>, val amplitudes: List<Int>) : HapticSpec

    data class Predefined(val effect: PredefinedEffect) : HapticSpec

    companion object {
        /** Mirrors `VibrationEffect.DEFAULT_AMPLITUDE`. */
        const val DEFAULT_AMPLITUDE = -1
    }
}

/**
 * Chooses the vibration for [pattern] at [intensity] (0 = off … 100):
 * - amplitude control: short one-shots / a double pulse for [HapticPattern.HEAVY], amplitude scaled by intensity;
 * - otherwise on API 29+: the platform's predefined effects (they cannot be scaled; only 0 turns them off);
 * - otherwise (API 26–28 without amplitude control): default-amplitude one-shots whose duration scales with intensity.
 */
fun hapticSpec(pattern: HapticPattern, intensity: Int, hasAmplitudeControl: Boolean, sdkInt: Int): HapticSpec {
    val level = intensity.coerceIn(0, MAX_INTENSITY)
    if (level == 0) return HapticSpec.None
    return when {
        hasAmplitudeControl -> amplitudeSpec(pattern, level)
        sdkInt >= PREDEFINED_EFFECTS_SDK -> HapticSpec.Predefined(
            when (pattern) {
                HapticPattern.TAP -> PredefinedEffect.CLICK
                HapticPattern.CONFIRM -> PredefinedEffect.HEAVY_CLICK
                HapticPattern.HEAVY -> PredefinedEffect.DOUBLE_CLICK
                HapticPattern.TICK -> PredefinedEffect.TICK
            },
        )
        else -> HapticSpec.OneShot(
            durationMs = (legacyDurationMs(pattern) * (MAX_INTENSITY + level) / (2 * MAX_INTENSITY)).coerceAtLeast(MIN_DURATION_MS),
            amplitude = HapticSpec.DEFAULT_AMPLITUDE,
        )
    }
}

private fun amplitudeSpec(pattern: HapticPattern, level: Int): HapticSpec {
    fun amp(peak: Int) = (peak * level / MAX_INTENSITY.toFloat()).roundToInt().coerceIn(1, MAX_AMPLITUDE)
    return when (pattern) {
        HapticPattern.TAP -> HapticSpec.OneShot(12, amp(170))
        HapticPattern.CONFIRM -> HapticSpec.OneShot(20, amp(230))
        HapticPattern.TICK -> HapticSpec.OneShot(6, amp(110))
        HapticPattern.HEAVY -> HapticSpec.Waveform(listOf(0, 35, 45, 35), listOf(0, amp(MAX_AMPLITUDE), 0, amp(200)))
    }
}

private fun legacyDurationMs(pattern: HapticPattern): Long = when (pattern) {
    HapticPattern.TAP -> 15
    HapticPattern.CONFIRM -> 25
    HapticPattern.HEAVY -> 45
    HapticPattern.TICK -> 8
}

private const val MAX_INTENSITY = 100
private const val MAX_AMPLITUDE = 255
private const val MIN_DURATION_MS = 4L
private const val PREDEFINED_EFFECTS_SDK = 29
