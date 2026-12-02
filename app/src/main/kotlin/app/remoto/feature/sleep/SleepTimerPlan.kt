package app.remoto.feature.sleep

import kotlin.math.roundToInt

/**
 * Pure scheduling math of the sleep timer.
 *
 * @property endsAt when the TV is turned off (epoch millis).
 * @property workDelayMs delay until the background work starts: [FADE_LEAD_MS] before [endsAt] when fading the
 *   volume, else at [endsAt].
 */
data class SleepTimerPlan(val endsAt: Long, val workDelayMs: Long, val fadeVolume: Boolean) {
    companion object {
        /** Presets offered in the sheet, in minutes. */
        val PRESETS = listOf(15, 30, 45, 60, 90)
        const val MIN_MINUTES = 1
        const val MAX_MINUTES = 12 * 60
        /** The volume fades out over the last two minutes. */
        const val FADE_LEAD_MS = 2 * 60_000L
        /** Volume changes during the fade. */
        const val FADE_STEPS = 8

        /** Plan for [minutes] from [now]; [minutes] is clamped to [MIN_MINUTES]..[MAX_MINUTES]. */
        fun create(now: Long, minutes: Int, fadeVolume: Boolean): SleepTimerPlan {
            val durationMs = minutes.coerceIn(MIN_MINUTES, MAX_MINUTES) * 60_000L
            val fade = fadeVolume && durationMs > FADE_LEAD_MS
            val delay = if (fade) durationMs - FADE_LEAD_MS else durationMs
            return SleepTimerPlan(endsAt = now + durationMs, workDelayMs = delay, fadeVolume = fade)
        }

        /**
         * Volume levels for a fade from [start] down to [floor] in [steps] equal-ish steps (excluding [start]); empty
         * when there is nothing to lower.
         */
        fun fadeLevels(start: Int, steps: Int = FADE_STEPS, floor: Int = 0): List<Int> {
            if (start <= floor || steps <= 0) return emptyList()
            return (1..steps).map { i -> (start - (start - floor) * i / steps.toFloat()).roundToInt() }.distinct().filter { it < start }
        }

        /** Whole minutes left until [endsAt] at [now], rounded up (0 once passed). */
        fun minutesLeft(endsAt: Long, now: Long): Int {
            val left = endsAt - now
            return if (left <= 0) 0 else ((left + 59_999) / 60_000).toInt()
        }
    }
}
