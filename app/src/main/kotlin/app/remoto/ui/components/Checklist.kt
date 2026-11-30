package app.remoto.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.remoto.core.haptics.HapticPattern
import app.remoto.ui.theme.Remoto
import app.remoto.ui.theme.RemotoMotion
import app.remoto.ui.theme.RemotoShapes
import app.remoto.ui.theme.SpaceGroteskFamily
import app.remoto.ui.theme.glass

/**
 * A numbered setup step. With [checked] = `null` it is a plain read-only step (pairing guide); otherwise the
 * whole row is a 48dp+ checkbox whose number circle turns into an animated green tick.
 */
@Composable
fun ChecklistStep(
    number: Int,
    text: String,
    modifier: Modifier = Modifier,
    checked: Boolean? = null,
    onCheckedChange: (Boolean) -> Unit = {},
) {
    val colors = Remoto.colors
    val reduce = Remoto.reduceMotion
    val haptics = rememberHapticPlayer()
    val done = checked == true
    val tint by animateColorAsState(if (done) colors.success else colors.accent, tween(if (reduce) 0 else 250), label = "stepTint")
    val rowModifier = if (checked == null) {
        modifier
    } else {
        modifier
            .heightIn(min = 48.dp)
            .toggleable(
                value = checked,
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                role = Role.Checkbox,
            ) {
                haptics.play(if (it) HapticPattern.CONFIRM else HapticPattern.TAP)
                onCheckedChange(it)
            }
    }
    Row(
        rowModifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Box(
            Modifier
                .size(36.dp)
                .glass(CircleShape, colors, fill = tint.copy(alpha = if (done) 0.24f else 0.18f), border = tint.copy(alpha = 0.45f))
                .clearAndSetSemantics { },
            contentAlignment = Alignment.Center,
        ) {
            AnimatedContent(
                targetState = done,
                transitionSpec = {
                    if (reduce) {
                        fadeIn(tween(0)) togetherWith fadeOut(tween(0))
                    } else {
                        (scaleIn(RemotoMotion.entrance(overshoot = true), initialScale = 0.4f) + fadeIn()) togetherWith
                            (scaleOut(targetScale = 0.6f) + fadeOut(tween(120)))
                    }
                },
                label = "stepTick",
            ) { isDone ->
                if (isDone) {
                    Icon(Icons.Rounded.Check, contentDescription = null, tint = colors.success, modifier = Modifier.size(22.dp))
                } else {
                    Text(number.toString(), fontFamily = SpaceGroteskFamily, fontWeight = FontWeight.SemiBold, color = colors.accent)
                }
            }
        }
        Text(
            text,
            style = MaterialTheme.typography.bodyLarge,
            color = if (done) colors.textSecondary else colors.textPrimary,
            modifier = Modifier.weight(1f).padding(top = 6.dp),
        )
    }
}

/** Small glass note with secondary text (tips, "in arrivo" explanations). */
@Composable
fun NoteText(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = Remoto.colors.textSecondary,
        modifier = modifier
            .fillMaxWidth()
            .glass(RemotoShapes.ButtonLarge, Remoto.colors)
            .padding(16.dp),
    )
}
