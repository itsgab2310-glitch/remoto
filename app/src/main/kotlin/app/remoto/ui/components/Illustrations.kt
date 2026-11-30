package app.remoto.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.clearAndSetSemantics
import app.remoto.ui.theme.Remoto

/** Infinite 0→1→0 "breathing" value; constant [still] with reduced motion. */
@Composable
private fun breathing(durationMs: Int, still: Float = 0.5f): Float {
    if (Remoto.reduceMotion) return still
    val t = rememberInfiniteTransition(label = "breath")
    return t.animateFloat(0f, 1f, infiniteRepeatable(tween(durationMs, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "b").value
}

/** Fractions of the TV drawing, shared by the Canvas and the overlay content. */
private const val SCREEN_TOP = 0.06f
private const val SCREEN_BOTTOM = 0.80f
private const val SCREEN_SIDE = 0.04f

private fun DrawScope.tvBody(colors: app.remoto.ui.theme.RemotoColors, glow: Color, glowLevel: Float) {
    val w = size.width
    val h = size.height
    val frameTop = 0f
    val frameBottom = h * 0.86f
    // Glow behind the TV.
    drawCircle(
        Brush.radialGradient(
            listOf(glow.copy(alpha = 0.28f + 0.18f * glowLevel), Color.Transparent),
            center = Offset(w / 2f, frameBottom / 2f),
            radius = w * 0.75f,
        ),
        radius = w * 0.75f,
        center = Offset(w / 2f, frameBottom / 2f),
    )
    // Frame.
    drawRoundRect(
        color = Color(0xFF151925),
        topLeft = Offset(0f, frameTop),
        size = Size(w, frameBottom),
        cornerRadius = CornerRadius(w * 0.06f),
    )
    drawRoundRect(
        color = Color.White.copy(alpha = 0.14f),
        topLeft = Offset(0f, frameTop),
        size = Size(w, frameBottom),
        cornerRadius = CornerRadius(w * 0.06f),
        style = Stroke(1.5f),
    )
    // Screen.
    val sTop = h * SCREEN_TOP
    val sLeft = w * SCREEN_SIDE
    val sSize = Size(w - 2 * sLeft, h * SCREEN_BOTTOM - sTop)
    drawRoundRect(
        Brush.radialGradient(
            listOf(glow.copy(alpha = 0.32f + 0.12f * glowLevel), colors.backgroundBottom),
            center = Offset(w / 2f, sTop + sSize.height * 0.45f),
            radius = w * 0.6f,
        ),
        topLeft = Offset(sLeft, sTop),
        size = sSize,
        cornerRadius = CornerRadius(w * 0.035f),
    )
    // Stand.
    val standY = frameBottom
    drawLine(Color.White.copy(alpha = 0.22f), Offset(w * 0.30f, standY), Offset(w * 0.24f, h * 0.98f), strokeWidth = w * 0.022f, cap = StrokeCap.Round)
    drawLine(Color.White.copy(alpha = 0.22f), Offset(w * 0.70f, standY), Offset(w * 0.76f, h * 0.98f), strokeWidth = w * 0.022f, cap = StrokeCap.Round)
}

/**
 * Compose-drawn TV with an accent glow that breathes gently; [screen] is drawn centered on its screen
 * (e.g. the pairing code). The drawing itself is hidden from accessibility; [screen] content is not.
 */
@Composable
fun TvIllustration(
    modifier: Modifier = Modifier,
    glow: Color = Remoto.colors.accent,
    screen: @Composable BoxScope.() -> Unit = {},
) {
    val colors = Remoto.colors
    val level = breathing(2200)
    BoxWithConstraints(modifier.aspectRatio(1.45f)) {
        Canvas(Modifier.fillMaxSize().clearAndSetSemantics { }) { tvBody(colors, glow, level) }
        Box(
            Modifier
                .padding(
                    start = maxWidth * SCREEN_SIDE,
                    end = maxWidth * SCREEN_SIDE,
                    top = maxHeight * SCREEN_TOP,
                )
                .fillMaxWidth()
                .height(maxHeight * (SCREEN_BOTTOM - SCREEN_TOP)),
            contentAlignment = Alignment.Center,
            content = screen,
        )
    }
}

/** Mood of the [FaceTv] mascot. */
enum class TvMood { SLEEPY, PUZZLED }

/**
 * Friendly TV mascot for empty states: [TvMood.SLEEPY] with closed eyes and floating "z"s, [TvMood.PUZZLED] with
 * a raised brow and a wavy mouth.
 */
@Composable
fun FaceTv(mood: TvMood, modifier: Modifier = Modifier) {
    val colors = Remoto.colors
    val level = breathing(2600)
    val reduce = Remoto.reduceMotion
    val float = if (reduce) {
        0.5f
    } else {
        rememberInfiniteTransition(label = "z").animateFloat(
            0f, 1f, infiniteRepeatable(tween(2400, easing = LinearEasing)), label = "zf",
        ).value
    }
    Box(modifier.aspectRatio(1.45f).clearAndSetSemantics { }) {
        Canvas(Modifier.fillMaxSize()) {
            tvBody(colors, colors.accent, level)
            val w = size.width
            val h = size.height
            val eyeY = h * 0.38f
            val stroke = Stroke(w * 0.025f, cap = StrokeCap.Round)
            val face = colors.textPrimary.copy(alpha = 0.85f)
            when (mood) {
                TvMood.SLEEPY -> {
                    for (x in listOf(0.36f, 0.64f)) {
                        drawArc(face, 20f, 140f, false, Offset(w * x - w * 0.06f, eyeY - h * 0.05f), Size(w * 0.12f, h * 0.1f), style = stroke)
                    }
                    drawArc(face, 200f, 140f, false, Offset(w * 0.46f, h * 0.53f), Size(w * 0.08f, h * 0.08f), style = stroke)
                    // Floating "z"s drawn as paths (no text).
                    for (i in 0..1) {
                        val p = (float + i * 0.5f) % 1f
                        val zx = w * (0.78f + 0.08f * p)
                        val zy = h * (0.22f - 0.18f * p)
                        val s = w * (0.05f + 0.02f * i)
                        val z = Path().apply {
                            moveTo(zx, zy); lineTo(zx + s, zy); lineTo(zx, zy + s); lineTo(zx + s, zy + s)
                        }
                        drawPath(z, colors.accent.copy(alpha = (1f - p) * 0.9f), style = Stroke(w * 0.014f, cap = StrokeCap.Round))
                    }
                }
                TvMood.PUZZLED -> {
                    drawCircle(face, radius = w * 0.028f, center = Offset(w * 0.37f, eyeY))
                    drawCircle(face, radius = w * 0.028f, center = Offset(w * 0.63f, eyeY))
                    drawLine(face, Offset(w * 0.57f, eyeY - h * 0.1f - h * 0.02f * level), Offset(w * 0.69f, eyeY - h * 0.08f), strokeWidth = w * 0.02f, cap = StrokeCap.Round)
                    val mouth = Path().apply {
                        moveTo(w * 0.40f, h * 0.58f)
                        cubicTo(w * 0.45f, h * 0.54f, w * 0.50f, h * 0.62f, w * 0.55f, h * 0.58f)
                        cubicTo(w * 0.58f, h * 0.56f, w * 0.60f, h * 0.57f, w * 0.61f, h * 0.58f)
                    }
                    drawPath(mouth, face, style = stroke)
                }
            }
        }
    }
}
