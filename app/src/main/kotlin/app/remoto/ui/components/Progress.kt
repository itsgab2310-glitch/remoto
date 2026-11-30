package app.remoto.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.remoto.ui.theme.Remoto

/** Network scanning spinner: two arcs turning at different speeds (static arc with reduced motion). */
@Composable
fun ScanningSpinner(modifier: Modifier = Modifier, size: Dp = 20.dp, color: Color = Remoto.colors.accent) {
    val reduce = Remoto.reduceMotion
    val t = rememberInfiniteTransition(label = "scan")
    val a by t.animateFloat(0f, 360f, infiniteRepeatable(tween(1100, easing = LinearEasing)), label = "a")
    val b by t.animateFloat(360f, 0f, infiniteRepeatable(tween(1700, easing = LinearEasing)), label = "b")
    Canvas(modifier.size(size)) {
        val w = 2.dp.toPx()
        val inset = w
        rotate(if (reduce) 0f else a) {
            drawArc(color, 0f, 110f, false, Offset(inset, inset), Size(this.size.width - 2 * inset, this.size.height - 2 * inset), style = Stroke(w, cap = StrokeCap.Round))
        }
        val inner = this.size.width * 0.24f
        rotate(if (reduce) 180f else b) {
            drawArc(color.copy(alpha = 0.5f), 0f, 80f, false, Offset(inner, inner), Size(this.size.width - 2 * inner, this.size.height - 2 * inner), style = Stroke(w, cap = StrokeCap.Round))
        }
    }
}

/** Three bouncing dots: "waiting" / "working" indicator. */
@Composable
fun WaitingDots(modifier: Modifier = Modifier, color: Color = Remoto.colors.accent) {
    val reduce = Remoto.reduceMotion
    val t = rememberInfiniteTransition(label = "dots")
    val phase by t.animateFloat(0f, 1f, infiniteRepeatable(tween(1200, easing = LinearEasing), RepeatMode.Restart), label = "phase")
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        repeat(3) { i ->
            Canvas(Modifier.size(8.dp)) {
                val local = ((phase - i * 0.18f) % 1f + 1f) % 1f
                val lift = if (reduce) 0f else kotlin.math.sin((local.coerceIn(0f, 0.5f) / 0.5f) * Math.PI).toFloat()
                drawCircle(color.copy(alpha = 0.45f + 0.55f * lift), radius = this.size.minDimension / 2f * (0.75f + 0.25f * lift))
            }
        }
    }
}

/** Success check: a circle and a check mark drawn progressively (instant with reduced motion). */
@Composable
fun AnimatedCheck(modifier: Modifier = Modifier, size: Dp = 96.dp, color: Color = Remoto.colors.success) {
    val reduce = Remoto.reduceMotion
    val circle = remember { Animatable(if (reduce) 1f else 0f) }
    val tick = remember { Animatable(if (reduce) 1f else 0f) }
    LaunchedEffect(Unit) {
        if (!reduce) {
            circle.animateTo(1f, tween(420, easing = FastOutSlowInEasing))
            tick.animateTo(1f, tween(320, easing = FastOutSlowInEasing))
        }
    }
    Canvas(modifier.size(size)) {
        val stroke = this.size.minDimension * 0.06f
        drawCircle(color.copy(alpha = 0.14f * circle.value), radius = this.size.minDimension / 2f * circle.value)
        drawArc(
            color, -90f, 360f * circle.value, false,
            Offset(stroke, stroke), Size(this.size.width - 2 * stroke, this.size.height - 2 * stroke),
            style = Stroke(stroke, cap = StrokeCap.Round),
        )
        val w = this.size.width
        val h = this.size.height
        val path = Path().apply {
            moveTo(w * 0.30f, h * 0.52f)
            lineTo(w * 0.44f, h * 0.66f)
            lineTo(w * 0.71f, h * 0.38f)
        }
        val measure = PathMeasure().apply { setPath(path, false) }
        val partial = Path()
        measure.getSegment(0f, measure.length * tick.value, partial, true)
        drawPath(partial, color, style = Stroke(stroke * 1.2f, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}
