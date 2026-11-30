package app.remoto.ui.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.dp
import kotlin.math.max

/**
 * Frosted glass: translucent white fill, a soft top highlight and a hairline border, clipped to [shape].
 * [fill] / [border] override the palette (e.g. accent-tinted glass).
 */
fun Modifier.glass(
    shape: Shape,
    colors: RemotoColors,
    fill: Color = colors.glass,
    border: Color = colors.glassBorder,
): Modifier = this
    .clip(shape)
    .background(fill, shape)
    .background(Brush.verticalGradient(0f to colors.glassHighlight, 0.5f to Color.Transparent), shape)
    .then(if (border.alpha > 0f) Modifier.border(1.dp, border, shape) else Modifier)

/** App background: a radial gradient lit from the top center. */
fun Modifier.remotoBackground(colors: RemotoColors): Modifier = this
    .background(colors.backgroundBottom)
    .drawBehind {
        drawRect(
            Brush.radialGradient(
                colors = listOf(colors.backgroundTop, colors.backgroundBottom),
                center = Offset(size.width / 2f, 0f),
                radius = max(size.width, size.height) * 0.85f,
            ),
        )
    }

/** Soft colored glow drawn behind a circular element (e.g. the OK button); [intensity] 0..1. */
fun Modifier.softGlow(color: Color, intensity: Float, spread: Float = 1.6f): Modifier = drawBehind {
    if (intensity <= 0f) return@drawBehind
    val radius = size.minDimension / 2f * spread
    drawCircle(
        Brush.radialGradient(
            0f to color.copy(alpha = 0.55f * intensity),
            0.55f to color.copy(alpha = 0.18f * intensity),
            1f to Color.Transparent,
            center = center,
            radius = radius,
        ),
        radius = radius,
    )
}
