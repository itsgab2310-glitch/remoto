package app.remoto.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.remoto.feature.pairing.CodeFormat
import app.remoto.ui.theme.Remoto
import app.remoto.ui.theme.RemotoShapes
import app.remoto.ui.theme.SpaceGroteskFamily
import app.remoto.ui.theme.glass

/**
 * Pairing code entry backed by ONE real text field (IME, paste, autofill and TalkBack work as usual):
 * fixed-length formats are drawn as boxes ([CodeFormat.length]: 6 for Android TV, 4 for a Bravia PIN), free-form
 * ones ([CodeFormat.PRE_SHARED_KEY]) as a single glass field. Sanitizing (upper-case, allowed characters) stays in
 * the ViewModel through [onCodeChange].
 */
@Composable
fun CodeInput(
    format: CodeFormat,
    code: String,
    onCodeChange: (String) -> Unit,
    onDone: () -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    isError: Boolean = false,
    enabled: Boolean = true,
    focusRequester: FocusRequester = remember { FocusRequester() },
) {
    val colors = Remoto.colors
    val length = format.length
    val keyboard = KeyboardOptions(
        capitalization = if (format == CodeFormat.HEX_6) KeyboardCapitalization.Characters else KeyboardCapitalization.None,
        autoCorrectEnabled = false,
        keyboardType = when (format) {
            CodeFormat.DIGITS_4 -> KeyboardType.NumberPassword
            CodeFormat.HEX_6 -> KeyboardType.Ascii
            CodeFormat.PRE_SHARED_KEY -> KeyboardType.Password
        },
        imeAction = ImeAction.Done,
    )
    val textStyle = TextStyle(
        color = colors.textPrimary,
        fontFamily = SpaceGroteskFamily,
        fontWeight = FontWeight.SemiBold,
        fontSize = if (length == null) 20.sp else 26.sp,
    )
    BasicTextField(
        value = code,
        onValueChange = onCodeChange,
        enabled = enabled,
        singleLine = true,
        textStyle = textStyle,
        cursorBrush = SolidColor(colors.accent),
        keyboardOptions = keyboard,
        keyboardActions = KeyboardActions(onDone = { onDone() }),
        modifier = modifier
            .fillMaxWidth()
            .focusRequester(focusRequester)
            .semantics { contentDescription = label },
        decorationBox = { inner ->
            if (length == null) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = 60.dp)
                        .glass(RemotoShapes.Button, colors, border = if (isError) colors.warning else colors.accent.copy(alpha = 0.5f))
                        .padding(horizontal = 20.dp, vertical = 16.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    if (code.isEmpty()) Text(label, style = MaterialTheme.typography.bodyLarge, color = colors.textSecondary)
                    inner()
                }
            } else {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)) {
                    repeat(length) { i ->
                        CodeBox(
                            char = code.getOrNull(i),
                            active = enabled && i == code.length.coerceAtMost(length - 1) && code.length < length,
                            isError = isError,
                            textStyle = textStyle,
                            modifier = Modifier.weight(1f).widthIn(max = 56.dp),
                        )
                    }
                }
                // The real field stays composed (cursor / IME / accessibility) but invisible.
                Box(Modifier.alpha(0f).heightIn(max = 1.dp)) { inner() }
            }
        },
    )
}

@Composable
private fun CodeBox(char: Char?, active: Boolean, isError: Boolean, textStyle: TextStyle, modifier: Modifier) {
    val colors = Remoto.colors
    val reduce = Remoto.reduceMotion
    val border by animateColorAsState(
        when {
            isError -> colors.warning
            active -> colors.accent
            char != null -> colors.accent.copy(alpha = 0.35f)
            else -> colors.glassBorder
        },
        label = "codeBorder",
    )
    val pop = remember { Animatable(1f) }
    LaunchedEffect(char) {
        if (char != null && !reduce) {
            pop.snapTo(0.8f)
            pop.animateTo(1f, spring(Spring.DampingRatioMediumBouncy, Spring.StiffnessMedium))
        }
    }
    Box(
        modifier
            .aspectRatio(0.82f)
            .heightIn(min = 56.dp)
            .glass(RemotoShapes.Small, colors, fill = if (active) colors.accent.copy(alpha = 0.10f) else colors.glass, border = border),
        contentAlignment = Alignment.Center,
    ) {
        if (char != null) {
            Text(
                char.toString(),
                style = textStyle,
                modifier = Modifier.graphicsLayer {
                    scaleX = pop.value
                    scaleY = pop.value
                },
            )
        }
    }
}
