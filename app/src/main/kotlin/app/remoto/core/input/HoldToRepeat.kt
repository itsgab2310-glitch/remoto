package app.remoto.core.input

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import app.remoto.core.model.RemoteKey
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Timing of press-and-hold auto-repeat for one group of keys.
 *
 * @property initialDelayMs from the press to the first repeat.
 * @property intervalMs between repeats.
 * @property minIntervalMs interval used once the key has been held for [accelerateAfterMs] (mild acceleration);
 *   equal to [intervalMs] for no acceleration.
 * @property accelerateAfterMs hold time (from the press) after which [minIntervalMs] applies.
 * @property maxSteps cap on commands per hold, the first press included (runaway protection); repeats stop there
 *   until the key is released.
 */
data class RepeatProfile(
    val initialDelayMs: Long,
    val intervalMs: Long,
    val minIntervalMs: Long = intervalMs,
    val accelerateAfterMs: Long = Long.MAX_VALUE,
    val maxSteps: Int = Int.MAX_VALUE,
) {
    init {
        require(initialDelayMs >= 0 && minIntervalMs in 1..intervalMs && maxSteps >= 1)
    }

    /** Interval to wait before the next repeat when the key has been held for [heldMs]. */
    fun intervalAt(heldMs: Long): Long = if (heldMs >= accelerateAfterMs) minIntervalMs else intervalMs

    companion object {
        /** Volume: moderate, very mild speed-up after 2 s, at most 20 steps per hold. */
        val VOLUME = RepeatProfile(
            initialDelayMs = 400,
            intervalMs = 220,
            minIntervalMs = 180,
            accelerateAfterMs = 2_000,
            maxSteps = 20,
        )

        /** Channels: slow, zapping one by one stays easy. */
        val CHANNEL = RepeatProfile(initialDelayMs = 500, intervalMs = 450)

        /** D-pad arrows: quick enough to scroll long lists. */
        val DPAD = RepeatProfile(initialDelayMs = 400, intervalMs = 180)

        /** Profile for [key], or `null` when the key must not auto-repeat (OK, power, apps…). */
        fun forKey(key: RemoteKey): RepeatProfile? = when (key) {
            RemoteKey.VOLUME_UP, RemoteKey.VOLUME_DOWN -> VOLUME
            RemoteKey.CHANNEL_UP, RemoteKey.CHANNEL_DOWN -> CHANNEL
            RemoteKey.UP, RemoteKey.DOWN, RemoteKey.LEFT, RemoteKey.RIGHT -> DPAD
            else -> null
        }
    }
}

/**
 * Calls [onFire] once right away (`isRepeat = false`), then — while the caller keeps this coroutine alive —
 * repeats following [profile] (`isRepeat = true`), and returns once [RepeatProfile.maxSteps] is reached.
 * Cancel it on release.
 *
 * Design choice: holding repeats discrete `KeyAction.PRESS` commands instead of sending `KeyAction.DOWN` …
 * `KeyAction.UP`. It works identically on every protocol (Bravia IRCC has no real press-and-hold), the cadence is
 * ours rather than the TV's, and a connection lost mid-hold can never leave a key stuck down on the TV.
 */
suspend fun repeatWhileHeld(profile: RepeatProfile, onFire: (isRepeat: Boolean) -> Unit) {
    onFire(false)
    var steps = 1
    var heldMs = profile.initialDelayMs
    delay(profile.initialDelayMs)
    while (steps < profile.maxSteps) {
        onFire(true)
        steps++
        val wait = profile.intervalAt(heldMs)
        delay(wait)
        heldMs += wait
    }
}

/**
 * Non-visual modifier for remote buttons: a tap fires once; with a [profile], press-and-hold repeats
 * (see [repeatWhileHeld]). Exposes a click action to accessibility services.
 * Typically `Modifier.holdToRepeat(RepeatProfile.forKey(key)) { isRepeat -> … }`.
 */
fun Modifier.holdToRepeat(
    profile: RepeatProfile?,
    enabled: Boolean = true,
    onFire: (isRepeat: Boolean) -> Unit,
): Modifier = semantics {
    role = Role.Button
    if (enabled) onClick { onFire(false); true }
}.pointerInput(enabled, profile) {
    if (!enabled) return@pointerInput
    coroutineScope {
        detectTapGestures(
            onPress = {
                val firing = launch {
                    if (profile == null) onFire(false) else repeatWhileHeld(profile, onFire)
                }
                tryAwaitRelease()
                firing.cancel()
            },
        )
    }
}
