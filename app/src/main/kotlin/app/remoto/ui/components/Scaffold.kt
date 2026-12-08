package app.remoto.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.remoto.R
import app.remoto.ui.theme.Remoto
import app.remoto.ui.theme.RemotoShapes
import app.remoto.ui.theme.glass
import app.remoto.ui.theme.remotoBackground

/**
 * Common page frame: radial background, safe-drawing insets, an optional back button + [topLabel] row, and a
 * vertically scrollable, width-capped column of [content].
 */
@Composable
fun RemotoPage(
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
    topLabel: String? = null,
    topActions: @Composable () -> Unit = {},
    content: @Composable ColumnScope.() -> Unit,
) {
    Box(modifier.fillMaxSize().remotoBackground(Remoto.colors), contentAlignment = Alignment.TopCenter) {
        Column(
            Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .verticalScroll(rememberScrollState())
                .widthIn(max = 560.dp)
                // Generous bottom room so the last card / button scrolls fully clear of the gesture bar.
                .padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            if (onBack != null || topLabel != null) {
                Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (onBack != null) {
                        GlassIconButton(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.action_back), onBack)
                    }
                    if (topLabel != null) {
                        Text(
                            topLabel,
                            style = MaterialTheme.typography.labelLarge,
                            color = Remoto.colors.textSecondary,
                            modifier = Modifier.padding(start = 14.dp).weight(1f),
                        )
                    } else {
                        Box(Modifier.weight(1f))
                    }
                    topActions()
                }
            }
            content()
        }
    }
}

/** Screen title (Space Grotesk), marked as a heading. */
@Composable
fun PageTitle(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.headlineMedium,
        color = Remoto.colors.textPrimary,
        modifier = modifier.semantics { heading() },
    )
}

@Composable
fun BodyText(text: String, modifier: Modifier = Modifier, color: Color = Remoto.colors.textSecondary) {
    Text(text, style = MaterialTheme.typography.bodyLarge, color = color, modifier = modifier)
}

/** Tinted glass card with a leading icon, for warnings (amber) or reassurance (green). */
@Composable
fun TintedCard(
    tint: Color,
    icon: ImageVector,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Row(
        modifier
            .fillMaxWidth()
            .glass(RemotoShapes.ButtonLarge, Remoto.colors, fill = tint.copy(alpha = 0.10f), border = tint.copy(alpha = 0.32f))
            .padding(16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(icon, contentDescription = null, tint = tint)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp), content = content)
    }
}

/** Amber card announcing an error to TalkBack. */
@Composable
fun WarningCard(message: String, modifier: Modifier = Modifier, action: @Composable () -> Unit = {}) {
    TintedCard(Remoto.colors.warning, Icons.Rounded.WarningAmber, modifier.semantics { liveRegion = LiveRegionMode.Polite }) {
        Text(message, style = MaterialTheme.typography.bodyMedium, color = Remoto.colors.textPrimary)
        action()
    }
}

/** Single-line glass text field with a small label on top. */
@Composable
fun GlassTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    keyboardOptions: androidx.compose.foundation.text.KeyboardOptions = androidx.compose.foundation.text.KeyboardOptions.Default,
    keyboardActions: androidx.compose.foundation.text.KeyboardActions = androidx.compose.foundation.text.KeyboardActions.Default,
) {
    val colors = Remoto.colors
    androidx.compose.foundation.text.BasicTextField(
        value = value,
        onValueChange = onValueChange,
        singleLine = true,
        textStyle = MaterialTheme.typography.bodyLarge.copy(color = colors.textPrimary),
        cursorBrush = androidx.compose.ui.graphics.SolidColor(colors.accent),
        keyboardOptions = keyboardOptions,
        keyboardActions = keyboardActions,
        modifier = modifier.fillMaxWidth().semantics { contentDescription = label },
        decorationBox = { inner ->
            Column(
                Modifier
                    .fillMaxWidth()
                    .glass(RemotoShapes.Small, colors, border = colors.accent.copy(alpha = 0.45f))
                    .padding(horizontal = 16.dp, vertical = 10.dp),
            ) {
                Text(label, style = MaterialTheme.typography.labelMedium, color = colors.textSecondary)
                Box(Modifier.heightIn(min = 28.dp), contentAlignment = Alignment.CenterStart) { inner() }
            }
        },
    )
}
