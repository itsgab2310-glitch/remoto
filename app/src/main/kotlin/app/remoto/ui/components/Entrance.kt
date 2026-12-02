package app.remoto.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import app.remoto.ui.theme.LocalReduceMotion
import app.remoto.ui.theme.RemotoMotion
import kotlinx.coroutines.delay

/**
 * Staggered entrance of one screen section: fade in, slide up a little and scale 0.96 → 1 after
 * `index × STAGGER_MS`. [overshoot] adds a gentle bounce (the D-pad). Skipped when [play] is false or with
 * reduced motion.
 */
@Composable
fun EntranceItem(
    index: Int,
    modifier: Modifier = Modifier,
    play: Boolean = true,
    overshoot: Boolean = false,
    content: @Composable () -> Unit,
) {
    val animate = play && !LocalReduceMotion.current
    val progress = remember { Animatable(if (animate) 0f else 1f) }
    if (animate) {
        LaunchedEffect(Unit) {
            delay(index * RemotoMotion.STAGGER_MS)
            progress.animateTo(1f, RemotoMotion.entrance(overshoot))
        }
    }
    Box(
        modifier.graphicsLayer {
            val p = progress.value
            alpha = p.coerceIn(0f, 1f)
            val from = if (overshoot) 0.86f else 0.96f
            val s = from + (1f - from) * p
            scaleX = s
            scaleY = s
            translationY = (1f - p.coerceIn(0f, 1f)) * 18.dp.toPx()
        },
    ) { content() }
}
