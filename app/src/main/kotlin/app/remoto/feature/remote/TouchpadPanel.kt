package app.remoto.feature.remote

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.remoto.R
import app.remoto.core.haptics.HapticPattern
import app.remoto.core.input.RepeatProfile
import app.remoto.core.input.contentDescriptionRes
import app.remoto.core.model.RemoteKey
import app.remoto.ui.components.HapticPlayer
import app.remoto.ui.components.rememberHapticPlayer
import app.remoto.ui.theme.Remoto
import app.remoto.ui.theme.RemotoShapes
import app.remoto.ui.theme.glass
import kotlin.math.abs
import kotlin.math.hypot

/** Gesture thresholds of the touchpad. */
internal object TouchpadTuning {
    /** Drag distance that counts as a swipe. */
    const val SWIPE_DP = 36f
    /** Shorter drag that still counts when the finger was flicked faster than [FLICK_DP_PER_S]. */
    const val FLICK_MIN_DP = 14f
    const val FLICK_DP_PER_S = 550f
    /** Two-finger vertical travel per volume step. */
    const val VOLUME_STEP_DP = 22f
    /** Minimum time between two-finger volume steps (scroll or pinch). */
    const val VOLUME_THROTTLE_MS = 220L
    /** Change of the distance between two fingers per pinch volume step (spread = up, pinch = down). */
    const val PINCH_STEP_DP = 40f
    /** A tap must stay under this travel and duration. */
    const val TAP_SLOP_DP = 10f
    const val TAP_MS = 300L
    /** Trail points fade out over this long. */
    const val TRAIL_MS = 450L
}

private data class TrailPoint(val position: Offset, val at: Long, val ripple: Boolean)

/**
 * Two-finger volume gestures: vertical scroll (up = louder) and pinch (spread = louder, pinch = quieter). Each move
 * adds to whichever gesture dominates it; a step fires once its distance is reached, at most every [throttleMs].
 */
internal class TwoFingerVolume(
    private val scrollStepPx: Float,
    private val pinchStepPx: Float,
    private val throttleMs: Long = TouchpadTuning.VOLUME_THROTTLE_MS,
) {
    private var scroll = 0f
    private var pinch = 0f
    private var lastFireAt: Long? = null

    /** Feeds one move ([spanDelta]: change of finger distance, [dy]: mean vertical move); returns a key to send. */
    fun onMove(spanDelta: Float, dy: Float, time: Long): RemoteKey? {
        if (abs(spanDelta) > abs(dy)) pinch += spanDelta else scroll += dy
        val last = lastFireAt
        if (last != null && time - last < throttleMs) return null
        val key = when {
            abs(pinch) >= pinchStepPx -> if (pinch > 0) RemoteKey.VOLUME_UP else RemoteKey.VOLUME_DOWN
            abs(scroll) >= scrollStepPx -> if (scroll < 0) RemoteKey.VOLUME_UP else RemoteKey.VOLUME_DOWN
            else -> null
        } ?: return null
        pinch = 0f
        scroll = 0f
        lastFireAt = time
        return key
    }
}

/**
 * Glass touchpad: swipe = one D-pad key (holding the finger after a swipe repeats it at the D-pad cadence),
 * tap = OK, two-finger vertical scroll or pinch / spread = volume (throttled, see [TwoFingerVolume]). Draws a fading
 * trail / ripple where touched.
 * TalkBack users get the five keys as custom actions.
 */
@Composable
fun TouchpadPanel(onKey: (RemoteKey) -> Unit, modifier: Modifier = Modifier) {
    val colors = Remoto.colors
    val reduce = Remoto.reduceMotion
    val haptics = rememberHapticPlayer()
    val currentOnKey by rememberUpdatedState(onKey)
    val trail = remember { mutableStateListOf<TrailPoint>() }
    var now by remember { mutableLongStateOf(0L) }
    val hasTrail = trail.isNotEmpty()
    LaunchedEffect(hasTrail) {
        while (trail.isNotEmpty()) {
            withFrameMillis { frame ->
                now = System.currentTimeMillis()
                trail.removeAll { now - it.at > TouchpadTuning.TRAIL_MS }
                frame
            }
        }
    }
    val description = stringResource(R.string.touchpad_description)
    val actions = listOf(RemoteKey.UP, RemoteKey.DOWN, RemoteKey.LEFT, RemoteKey.RIGHT, RemoteKey.VOLUME_UP, RemoteKey.VOLUME_DOWN)
        .map { key -> key to stringResource(key.contentDescriptionRes) }
    Box(
        modifier
            .fillMaxWidth()
            .heightIn(min = 320.dp)
            .glass(RemotoShapes.Card, colors)
            .testTag("touchpad")
            .semantics {
                contentDescription = description
                onClick { currentOnKey(RemoteKey.OK); true }
                customActions = actions.map { (key, label) -> CustomAccessibilityAction(label) { currentOnKey(key); true } }
            }
            .pointerInput(Unit) {
                touchpadGestures(
                    haptics = haptics,
                    onKey = { currentOnKey(it) },
                    onTrail = { position, ripple ->
                        if (!reduce) {
                            trail += TrailPoint(position, System.currentTimeMillis(), ripple)
                            if (trail.size > 40) trail.removeAt(0)
                        }
                    },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            trail.forEach { point ->
                val age = ((now.takeIf { it > 0 } ?: point.at) - point.at).coerceAtLeast(0L) / TouchpadTuning.TRAIL_MS.toFloat()
                val fade = (1f - age).coerceIn(0f, 1f)
                if (point.ripple) {
                    drawCircle(colors.accent.copy(alpha = 0.5f * fade), radius = 18.dp.toPx() + 40.dp.toPx() * age, center = point.position, style = Stroke(2.dp.toPx()))
                } else {
                    drawCircle(
                        Brush.radialGradient(listOf(colors.accent.copy(alpha = 0.35f * fade), Color.Transparent), center = point.position, radius = 22.dp.toPx()),
                        radius = 22.dp.toPx(),
                        center = point.position,
                    )
                }
            }
        }
        Text(
            stringResource(R.string.touchpad_hint),
            style = MaterialTheme.typography.bodyMedium,
            color = colors.textSecondary,
            textAlign = TextAlign.Center,
            modifier = Modifier.align(Alignment.BottomCenter).padding(20.dp),
        )
    }
}

private suspend fun PointerInputScope.touchpadGestures(
    haptics: HapticPlayer,
    onKey: (RemoteKey) -> Unit,
    onTrail: (Offset, Boolean) -> Unit,
) {
    val swipe = TouchpadTuning.SWIPE_DP.dp.toPx()
    val flickMin = TouchpadTuning.FLICK_MIN_DP.dp.toPx()
    val flickSpeed = TouchpadTuning.FLICK_DP_PER_S.dp.toPx()
    val volumeStep = TouchpadTuning.VOLUME_STEP_DP.dp.toPx()
    val pinchStep = TouchpadTuning.PINCH_STEP_DP.dp.toPx()
    val tapSlop = TouchpadTuning.TAP_SLOP_DP.dp.toPx()
    val repeat = RepeatProfile.DPAD
    awaitEachGesture {
        val down = awaitFirstDown()
        val start = down.uptimeMillis
        onTrail(down.position, true)
        val tracker = VelocityTracker().apply { addPosition(down.uptimeMillis, down.position) }
        var drag = Offset.Zero
        var travel = 0f
        var multiTouch = false
        val twoFinger = TwoFingerVolume(volumeStep, pinchStep)
        var heldKey: RemoteKey? = null
        var lastFireAt = 0L
        var repeats = 0
        var lastTime = start
        while (true) {
            // Poll so a finger held still after a swipe keeps repeating.
            val event = withTimeoutOrNull(repeat.intervalMs / 2) { awaitPointerEvent() }
            val time = event?.changes?.firstOrNull()?.uptimeMillis ?: android.os.SystemClock.uptimeMillis()
            lastTime = time
            if (event != null) {
                val pressed = event.changes.filter { it.pressed }
                if (pressed.isEmpty()) break
                if (pressed.size >= 2) {
                    multiTouch = true
                    heldKey = null
                    val (a, b) = pressed[0] to pressed[1]
                    val span = (a.position - b.position).getDistance()
                    val previousSpan = (a.previousPosition - b.previousPosition).getDistance()
                    val dy = pressed.map { it.positionChange().y }.average().toFloat()
                    twoFinger.onMove(span - previousSpan, dy, time)?.let { key ->
                        haptics.play(HapticPattern.TICK)
                        onKey(key)
                    }
                    pressed.forEach { it.consume() }
                    continue
                }
                val change = pressed.first()
                val delta = change.positionChange()
                drag += delta
                travel += hypot(delta.x, delta.y)
                tracker.addPosition(change.uptimeMillis, change.position)
                if (delta != Offset.Zero) onTrail(change.position, false)
                change.consume()
                if (!multiTouch && heldKey == null && hypot(drag.x, drag.y) >= swipe) {
                    val key = direction(drag)
                    haptics.play(HapticPattern.TAP)
                    onKey(key)
                    heldKey = key
                    lastFireAt = time
                    repeats = 0
                    drag = Offset.Zero
                } else if (heldKey != null && direction(drag) != heldKey && hypot(drag.x, drag.y) >= swipe) {
                    // Changed direction mid-drag: a new swipe.
                    val key = direction(drag)
                    haptics.play(HapticPattern.TAP)
                    onKey(key)
                    heldKey = key
                    lastFireAt = time
                    repeats = 0
                    drag = Offset.Zero
                }
            }
            val key = heldKey
            if (key != null && !multiTouch) {
                val due = if (repeats == 0) repeat.initialDelayMs else repeat.intervalMs
                if (time - lastFireAt >= due && repeats + 1 < repeat.maxSteps) {
                    haptics.play(HapticPattern.TICK)
                    onKey(key)
                    repeats++
                    lastFireAt = time
                }
            }
        }
        if (!multiTouch && heldKey == null) {
            val duration = lastTime - start
            val velocity = tracker.calculateVelocity()
            val speed = hypot(velocity.x, velocity.y)
            when {
                travel <= tapSlop && duration <= TouchpadTuning.TAP_MS -> {
                    haptics.play(HapticPattern.CONFIRM)
                    onKey(RemoteKey.OK)
                }
                hypot(drag.x, drag.y) >= flickMin && speed >= flickSpeed -> {
                    haptics.play(HapticPattern.TAP)
                    onKey(direction(drag))
                }
            }
        }
    }
}

/** Dominant axis of [drag] as a D-pad key (screen coordinates: y grows downward). */
internal fun direction(drag: Offset): RemoteKey =
    if (abs(drag.x) > abs(drag.y)) {
        if (drag.x > 0) RemoteKey.RIGHT else RemoteKey.LEFT
    } else {
        if (drag.y > 0) RemoteKey.DOWN else RemoteKey.UP
    }
