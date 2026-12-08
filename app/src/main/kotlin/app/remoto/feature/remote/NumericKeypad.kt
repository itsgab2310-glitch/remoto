package app.remoto.feature.remote

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.remoto.R
import app.remoto.core.haptics.HapticPattern
import app.remoto.core.input.contentDescriptionRes
import app.remoto.core.model.DigitKeys
import app.remoto.core.model.RemoteKey
import app.remoto.ui.components.ButtonTone
import app.remoto.ui.components.GlassButton
import app.remoto.ui.theme.Remoto
import app.remoto.ui.theme.RemotoShapes
import app.remoto.ui.theme.glass
import kotlinx.coroutines.delay

/**
 * 3×4 numeric keypad (content of a bottom sheet): 1–9, then Back · 0 · OK (OK and Back swap sides in left-handed
 * mode, so OK stays under the thumb). Digits send [RemoteKey.DIGIT_0]…; the typed number shows at the top and clears
 * after [KeypadBuffer.CLEAR_AFTER_MS] without keys. OK sends [RemoteKey.OK] and then [onDone] (closes the sheet).
 */
@Composable
fun NumericKeypad(
    onKey: (RemoteKey) -> Unit,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
    leftHanded: Boolean = false,
) {
    val colors = Remoto.colors
    var typed by remember { mutableStateOf("") }
    // Bumped on every key so the auto-clear timer restarts.
    var presses by remember { mutableIntStateOf(0) }
    LaunchedEffect(presses) {
        if (typed.isNotEmpty()) {
            delay(KeypadBuffer.CLEAR_AFTER_MS)
            typed = ""
        }
    }
    val emptyLabel = stringResource(R.string.keypad_empty)
    val typedLabel = stringResource(R.string.keypad_typed, typed)
    val reduce = Remoto.reduceMotion
    Column(modifier.fillMaxWidth().padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 64.dp)
                .glass(RemotoShapes.Card, colors)
                .testTag("keypad_display")
                .semantics {
                    liveRegion = LiveRegionMode.Polite
                    contentDescription = if (typed.isEmpty()) emptyLabel else typedLabel
                },
            contentAlignment = Alignment.Center,
        ) {
            AnimatedContent(
                targetState = typed,
                transitionSpec = { if (reduce) fadeIn(snapTween()) togetherWith fadeOut(snapTween()) else fadeIn() togetherWith fadeOut() },
                label = "typed",
            ) { value ->
                Text(
                    value.ifEmpty { emptyLabel },
                    style = if (value.isEmpty()) MaterialTheme.typography.bodyLarge else MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.SemiBold, letterSpacing = 4.sp),
                    color = if (value.isEmpty()) colors.textSecondary else colors.textPrimary,
                    modifier = Modifier.testTag("keypad_number"),
                )
            }
        }
        val press: (RemoteKey) -> Unit = { key ->
            val digit = DigitKeys.indexOf(key)
            typed = if (digit >= 0) KeypadBuffer.append(typed, digit) else ""
            presses++
            onKey(key)
        }
        val rows = listOf(listOf(1, 2, 3), listOf(4, 5, 6), listOf(7, 8, 9))
        rows.forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                row.forEach { digit -> DigitButton(digit, press, Modifier.weight(1f)) }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            val back: @Composable (Modifier) -> Unit = { m ->
                GlassButton(
                    onClick = { press(RemoteKey.BACK) },
                    modifier = m.heightIn(min = 64.dp),
                    shape = RemotoShapes.ButtonLarge,
                    tone = ButtonTone.Ghost,
                    contentDescription = stringResource(RemoteKey.BACK.contentDescriptionRes),
                ) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = null) }
            }
            val ok: @Composable (Modifier) -> Unit = { m ->
                GlassButton(
                    onClick = {
                        press(RemoteKey.OK)
                        onDone()
                    },
                    modifier = m.heightIn(min = 64.dp),
                    shape = RemotoShapes.ButtonLarge,
                    tone = ButtonTone.AccentTint,
                    haptic = HapticPattern.CONFIRM,
                    contentDescription = stringResource(R.string.keypad_ok_go),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(Icons.Rounded.Check, contentDescription = null, modifier = Modifier.size(20.dp))
                        Text(stringResource(R.string.key_ok), style = MaterialTheme.typography.titleMedium)
                    }
                }
            }
            if (leftHanded) ok(Modifier.weight(1f)) else back(Modifier.weight(1f))
            DigitButton(0, press, Modifier.weight(1f))
            if (leftHanded) back(Modifier.weight(1f)) else ok(Modifier.weight(1f))
        }
    }
}

@Composable
private fun DigitButton(digit: Int, onPress: (RemoteKey) -> Unit, modifier: Modifier) {
    val key = DigitKeys[digit]
    GlassButton(
        onClick = { onPress(key) },
        modifier = modifier.heightIn(min = 64.dp).testTag("keypad_$digit"),
        shape = RemotoShapes.ButtonLarge,
        contentDescription = stringResource(key.contentDescriptionRes),
    ) {
        Text(digit.toString(), style = MaterialTheme.typography.headlineSmall, color = Remoto.colors.textPrimary)
    }
}

private fun <T> snapTween() = androidx.compose.animation.core.snap<T>()
