package app.remoto.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.State
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.remoto.feature.remote.ConnectionUi
import app.remoto.ui.theme.Remoto
import app.remoto.ui.theme.RemotoColors

/** Color of the status dot for [status]. */
fun RemotoColors.statusColor(status: ConnectionUi): Color = when (status) {
    ConnectionUi.CONNECTING -> warning
    ConnectionUi.CONNECTED -> success
    ConnectionUi.RECONNECTING -> warning
    ConnectionUi.OFFLINE -> idle
    ConnectionUi.PAIRING_NEEDED -> accent
}

/**
 * Animated connection dot: CONNECTING pulses an expanding ring, CONNECTED blooms a soft glow once when it is
 * reached, RECONNECTING breathes slowly, PAIRING_NEEDED blinks, OFFLINE stays still and grey. The color animates
 * between states. Decorative animations are skipped with reduced motion.
 */
@Composable
fun StatusDot(status: ConnectionUi, modifier: Modifier = Modifier, size: Dp = 10.dp) {
    val colors = Remoto.colors
    val reduce = Remoto.reduceMotion
    val color by animateColorAsState(colors.statusColor(status), tween(450), label = "dotColor")
    val bloom = remember { Animatable(0f) }
    LaunchedEffect(status) {
        if (status == ConnectionUi.CONNECTED && !reduce) {
            bloom.snapTo(0f)
            bloom.animateTo(1f, tween(380, easing = FastOutSlowInEasing))
            bloom.animateTo(0.35f, tween(900, easing = FastOutSlowInEasing))
        } else {
            bloom.snapTo(if (status == ConnectionUi.CONNECTED) 0.35f else 0f)
        }
    }
    // Infinite transitions only run in the states that need them (no idle frames when connected / offline).
    val animated = !reduce && status in setOf(ConnectionUi.CONNECTING, ConnectionUi.RECONNECTING, ConnectionUi.PAIRING_NEEDED)
    // Animated values are State objects read only inside the Canvas draw lambda, so the dot redraws every frame
    // without recomposing.
    var ring: State<Float> = ZeroState
    var dotAlpha: State<Float> = OneState
    if (animated) {
        val transition = rememberInfiniteTransition(label = "status")
        when (status) {
            ConnectionUi.CONNECTING -> ring = transition.animateFloat(
                0f, 1f, infiniteRepeatable(tween(1300, easing = LinearEasing), RepeatMode.Restart), label = "ring",
            )
            ConnectionUi.RECONNECTING -> dotAlpha = transition.animateFloat(
                1f, 0.35f, infiniteRepeatable(tween(1400, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "breathe",
            )
            else -> dotAlpha = transition.animateFloat(
                1f,
                1f,
                infiniteRepeatable(
                    keyframes {
                        durationMillis = 1200
                        1f at 0
                        1f at 500
                        0.2f at 600
                        0.2f at 1000
                        1f at 1100
                    },
                ),
                label = "blink",
            )
        }
    }
    Canvas(modifier.size(size * 3)) {
        val r = size.toPx() / 2f
        if (status == ConnectionUi.CONNECTING && animated) {
            drawCircle(
                color.copy(alpha = 0.6f * (1f - ring.value)),
                radius = r * (1f + ring.value * 1.9f),
                style = Stroke(width = 1.5.dp.toPx()),
            )
        }
        if (bloom.value > 0f) {
            drawCircle(
                Brush.radialGradient(
                    listOf(color.copy(alpha = 0.55f * bloom.value), Color.Transparent),
                    center = center,
                    radius = r * (1.2f + 2f * bloom.value),
                ),
                radius = r * (1.2f + 2f * bloom.value),
            )
        }
        drawCircle(color.copy(alpha = dotAlpha.value), radius = r)
    }
}

/**
 * Status row of the remote: dot + "Sony Bravia · Connesso". The label crossfades between states and is a polite
 * live region so TalkBack announces connection changes.
 */
@Composable
fun StatusChip(status: ConnectionUi, deviceLine: String?, modifier: Modifier = Modifier) {
    val colors = Remoto.colors
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        StatusDot(status)
        AnimatedContent(
            targetState = status,
            transitionSpec = { fadeIn(tween(260)) togetherWith fadeOut(tween(200)) },
            label = "statusLabel",
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        ) { target ->
            val label = stringResource(target.labelRes)
            val labelColor by animateColorAsState(
                if (target == ConnectionUi.CONNECTED) colors.textSecondary else colors.statusColor(target).copy(alpha = 0.95f),
                label = "labelColor",
            )
            Text(
                text = if (deviceLine != null) stringResource(app.remoto.R.string.remote_status_line, deviceLine, label) else label,
                style = MaterialTheme.typography.bodyMedium,
                color = if (target == ConnectionUi.OFFLINE) colors.textSecondary else labelColor,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private val ZeroState: State<Float> = mutableFloatStateOf(0f)
private val OneState: State<Float> = mutableFloatStateOf(1f)
