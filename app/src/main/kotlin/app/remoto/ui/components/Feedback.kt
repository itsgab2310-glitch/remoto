package app.remoto.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.Stable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import app.remoto.core.haptics.HapticPattern
import app.remoto.core.haptics.Haptics
import app.remoto.ui.theme.LocalReduceMotion
import app.remoto.ui.theme.RemotoMotion

/**
 * [Haptics] for UI components, optional so previews and UI tests render without a vibrator.
 * `MainActivity` provides the same instance as `LocalHaptics`.
 */
val LocalOptionalHaptics = staticCompositionLocalOf<Haptics?> { null }

/** Plays a haptic [HapticPattern] (no-op without [LocalOptionalHaptics]). */
fun interface HapticPlayer {
    fun play(pattern: HapticPattern)
}

@Composable
fun rememberHapticPlayer(): HapticPlayer {
    val haptics = LocalOptionalHaptics.current
    return remember(haptics) { HapticPlayer { haptics?.perform(it) } }
}

/**
 * Observes whether a pointer is down on the element without consuming anything (runs in the Initial pass), so it
 * composes with any gesture modifier — e.g. `holdToRepeat`, which does not expose an interaction source.
 */
fun Modifier.observePress(onPressedChange: (Boolean) -> Unit): Modifier = pointerInput(Unit) {
    awaitEachGesture {
        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        onPressedChange(true)
        try {
            do {
                val event = awaitPointerEvent(PointerEventPass.Initial)
            } while (event.changes.any { it.pressed })
        } finally {
            onPressedChange(false)
        }
    }
}

/** Whether a pointer is down on an element (see [pressTracking]). */
@Stable
class PressState {
    var isPressed: Boolean by mutableStateOf(false)
        internal set
}

@Composable
fun rememberPressState(): PressState = remember { PressState() }

/** Animated press scale for [state]: bouncy spring to [pressedScale]; none with reduced motion. */
@Composable
fun animatedPressScale(state: PressState, pressedScale: Float = RemotoMotion.PRESSED_SCALE): State<Float> {
    val reduce = LocalReduceMotion.current
    return animateFloatAsState(if (state.isPressed && !reduce) pressedScale else 1f, RemotoMotion.press(), label = "pressScale")
}

/** Wires [state] to the pointer. */
fun Modifier.pressTracking(state: PressState): Modifier = observePress { state.isPressed = it }

/** Press tracking + spring scale in one go. */
@Composable
fun Modifier.pressScale(state: PressState = rememberPressState(), pressedScale: Float = RemotoMotion.PRESSED_SCALE): Modifier {
    val scale by animatedPressScale(state, pressedScale)
    return this.pressTracking(state).graphicsLayer {
        scaleX = scale
        scaleY = scale
    }
}
