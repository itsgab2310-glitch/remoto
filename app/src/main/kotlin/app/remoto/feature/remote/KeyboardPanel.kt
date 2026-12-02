package app.remoto.feature.remote

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Backspace
import androidx.compose.material.icons.automirrored.rounded.KeyboardReturn
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import app.remoto.R
import app.remoto.core.haptics.HapticPattern
import app.remoto.core.input.contentDescriptionRes
import app.remoto.core.model.RemoteKey
import app.remoto.ui.components.ButtonTone
import app.remoto.ui.components.GlassButton
import app.remoto.ui.components.PillLabel
import app.remoto.ui.components.RemoteKeyButton
import app.remoto.ui.theme.Remoto
import app.remoto.ui.theme.RemotoShapes
import app.remoto.ui.theme.glass

/**
 * Types on the TV: a text field whose content is sent with [onSendText] (send button or the IME action), plus
 * Delete / Enter keys. The soft keyboard opens automatically.
 */
@Composable
fun KeyboardPanel(onSendText: (String) -> Unit, onKey: (RemoteKey) -> Unit, modifier: Modifier = Modifier, autoFocus: Boolean = true) {
    val colors = Remoto.colors
    var text by rememberSaveable { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    if (autoFocus) {
        LaunchedEffect(Unit) {
            runCatching { focus.requestFocus() }
            keyboard?.show()
        }
    }
    val send = {
        if (text.isNotEmpty()) {
            onSendText(text)
            text = ""
        }
    }
    val hint = stringResource(R.string.keyboard_hint)
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            BasicTextField(
                value = text,
                onValueChange = { text = it },
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.textPrimary),
                cursorBrush = SolidColor(colors.accent),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { send() }),
                modifier = Modifier
                    .weight(1f)
                    .focusRequester(focus)
                    .semantics { contentDescription = hint },
                decorationBox = { inner ->
                    Box(
                        Modifier
                            .heightIn(min = 60.dp)
                            .glass(RemotoShapes.Button, colors, border = colors.accent.copy(alpha = 0.45f))
                            .padding(horizontal = 18.dp, vertical = 16.dp),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        if (text.isEmpty()) Text(hint, style = MaterialTheme.typography.bodyLarge, color = colors.textSecondary)
                        inner()
                    }
                },
            )
            GlassButton(
                onClick = send,
                modifier = Modifier.size(60.dp),
                shape = RemotoShapes.Button,
                tone = ButtonTone.Accent,
                enabled = text.isNotEmpty(),
                haptic = HapticPattern.CONFIRM,
                contentDescription = stringResource(R.string.keyboard_send),
            ) { Icon(Icons.AutoMirrored.Rounded.Send, contentDescription = null) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            RemoteKeyButton(
                key = RemoteKey.DEL,
                onKey = { key, _ -> onKey(key) },
                modifier = Modifier.weight(1f).heightIn(min = 56.dp),
                shape = RemotoShapes.Pill,
                contentDescription = null,
            ) { PillLabel(stringResource(RemoteKey.DEL.contentDescriptionRes), Icons.AutoMirrored.Rounded.Backspace) }
            RemoteKeyButton(
                key = RemoteKey.ENTER,
                onKey = { key, _ -> onKey(key) },
                modifier = Modifier.weight(1f).heightIn(min = 56.dp),
                shape = RemotoShapes.Pill,
                tone = ButtonTone.AccentTint,
                contentDescription = null,
            ) { PillLabel(stringResource(RemoteKey.ENTER.contentDescriptionRes), Icons.AutoMirrored.Rounded.KeyboardReturn) }
        }
    }
}
