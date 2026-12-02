package app.remoto.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.res.stringResource
import app.remoto.R
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.remoto.core.haptics.HapticPattern
import app.remoto.core.model.RemoteKey
import app.remoto.ui.theme.Remoto
import app.remoto.ui.theme.RemotoMotion
import app.remoto.ui.theme.RemotoShapes
import app.remoto.ui.theme.SpaceGroteskFamily
import app.remoto.ui.theme.glass

/**
 * Circular glass D-pad: four arrow keys (60dp targets, hold-to-repeat) around a filled accent OK button with a
 * soft glow. [onKey] receives `(key, isRepeat)`.
 */
@Composable
fun DPad(onKey: (RemoteKey, Boolean) -> Unit, modifier: Modifier = Modifier, size: Dp = 236.dp) {
    val colors = Remoto.colors
    val okSize = size * (96f / 236f)
    Box(modifier.size(size), contentAlignment = Alignment.Center) {
        Box(
            Modifier
                .size(size)
                .glass(CircleShape, colors)
                .drawBehind {
                    // Inner ring around the OK key.
                    drawCircle(Color.White.copy(alpha = 0.05f), radius = okSize.toPx() / 2f + 18.dp.toPx(), style = Stroke(1.dp.toPx()))
                },
        )
        val arrow = 60.dp
        val inset = 6.dp
        // Arrows point to screen directions whatever the layout direction: absolute alignment, rotated icon.
        DPadArrow(RemoteKey.UP, 0f, onKey, Modifier.align(Alignment.TopCenter).padding(top = inset).size(arrow))
        DPadArrow(RemoteKey.DOWN, 180f, onKey, Modifier.align(Alignment.BottomCenter).padding(bottom = inset).size(arrow))
        DPadArrow(RemoteKey.LEFT, -90f, onKey, Modifier.align(AbsoluteAlignment.CenterLeft).padding(start = inset).size(arrow))
        DPadArrow(RemoteKey.RIGHT, 90f, onKey, Modifier.align(AbsoluteAlignment.CenterRight).padding(end = inset).size(arrow))
        RemoteKeyButton(
            key = RemoteKey.OK,
            onKey = onKey,
            modifier = Modifier.size(okSize),
            shape = CircleShape,
            tone = ButtonTone.Accent,
        ) {
            Text(
                stringResource(R.string.key_ok),
                fontFamily = SpaceGroteskFamily,
                fontWeight = FontWeight.SemiBold,
                fontSize = 24.sp,
                color = colors.onAccent,
            )
        }
    }
}

@Composable
private fun DPadArrow(key: RemoteKey, rotation: Float, onKey: (RemoteKey, Boolean) -> Unit, modifier: Modifier) {
    RemoteKeyButton(key = key, onKey = onKey, modifier = modifier, shape = CircleShape, tone = ButtonTone.Ghost) {
        Icon(
            Icons.Rounded.KeyboardArrowUp,
            contentDescription = null,
            modifier = Modifier.size(30.dp).rotate(rotation),
            tint = Remoto.colors.textPrimary,
        )
    }
}

/**
 * Vertical rocker (volume / channel): [upKey] on top, [downKey] at the bottom, [label] in the middle. Both halves
 * auto-repeat while held. Grows with the font scale (min 128dp tall).
 */
@Composable
fun Rocker(
    upKey: RemoteKey,
    downKey: RemoteKey,
    label: String,
    onKey: (RemoteKey, Boolean) -> Unit,
    modifier: Modifier = Modifier,
    upIcon: ImageVector = Icons.Rounded.Add,
    downIcon: ImageVector = Icons.Rounded.Remove,
) {
    val colors = Remoto.colors
    Column(
        modifier
            .heightIn(min = 128.dp)
            .glass(RemotoShapes.Card, colors),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        RemoteKeyButton(
            key = upKey,
            onKey = onKey,
            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
            shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp, bottomStart = 12.dp, bottomEnd = 12.dp),
            tone = ButtonTone.Ghost,
        ) { Icon(upIcon, contentDescription = null, modifier = Modifier.size(24.dp)) }
        Text(
            label,
            style = MaterialTheme.typography.labelMedium,
            color = colors.textSecondary,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 6.dp),
        )
        RemoteKeyButton(
            key = downKey,
            onKey = onKey,
            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
            shape = RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp, bottomStart = 28.dp, bottomEnd = 28.dp),
            tone = ButtonTone.Ghost,
        ) { Icon(downIcon, contentDescription = null, modifier = Modifier.size(24.dp)) }
    }
}

/**
 * 60dp glass segmented control with a sliding accent indicator. Segments are tabs for accessibility.
 */
@Composable
fun <T> SegmentedBar(
    options: List<T>,
    selected: T,
    onSelect: (T) -> Unit,
    label: @Composable (T) -> String,
    icon: (T) -> ImageVector,
    modifier: Modifier = Modifier,
) {
    val colors = Remoto.colors
    val index = options.indexOf(selected).coerceAtLeast(0)
    val reduce = Remoto.reduceMotion
    val position by animateFloatAsState(
        index.toFloat(),
        if (reduce) androidx.compose.animation.core.snap() else RemotoMotion.press(),
        label = "segment",
    )
    val haptics = rememberHapticPlayer()
    val compact = options.size >= 4
    Row(
        modifier
            .heightIn(min = 60.dp)
            .glass(RemotoShapes.Pill, colors)
            .drawBehind {
                val n = options.size.coerceAtLeast(1)
                val segment = size.width / n
                val pad = 5.dp.toPx()
                val h = size.height - 2 * pad
                drawRoundRect(
                    brush = Brush.verticalGradient(listOf(colors.accent.copy(alpha = 0.26f), colors.accent.copy(alpha = 0.16f))),
                    topLeft = Offset(segment * position + pad, pad),
                    size = Size(segment - 2 * pad, h),
                    cornerRadius = CornerRadius(h / 2f),
                )
            }
            .selectableGroup(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        options.forEach { option ->
            val isSelected = option == selected
            val tint = if (isSelected) colors.accent else colors.textSecondary
            Box(
                Modifier
                    .weight(1f)
                    .heightIn(min = 60.dp)
                    .selectable(
                        selected = isSelected,
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        role = Role.Tab,
                    ) {
                        if (!isSelected) haptics.play(HapticPattern.TAP)
                        onSelect(option)
                    },
                contentAlignment = Alignment.Center,
            ) {
                if (compact) {
                    // Four or more segments: icon over a small label, so every label keeps fitting.
                    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(vertical = 6.dp)) {
                        Icon(icon(option), contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
                        Text(label(option), style = MaterialTheme.typography.labelSmall, color = tint, maxLines = 1, textAlign = TextAlign.Center)
                    }
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(icon(option), contentDescription = null, tint = tint, modifier = Modifier.size(20.dp))
                        Text(label(option), style = MaterialTheme.typography.labelLarge, color = tint, maxLines = 1)
                    }
                }
            }
        }
    }
}
