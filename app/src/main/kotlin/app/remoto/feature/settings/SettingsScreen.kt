package app.remoto.feature.settings

import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.DeleteForever
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import app.remoto.R
import app.remoto.core.data.settings.AppSettings
import app.remoto.core.data.settings.ThemeSkin
import app.remoto.ui.components.ButtonTone
import app.remoto.ui.components.PageTitle
import app.remoto.ui.components.PrimaryButton
import app.remoto.ui.components.RemotoPage
import app.remoto.ui.theme.Remoto
import app.remoto.ui.theme.RemotoPalette
import app.remoto.ui.theme.RemotoShapes
import app.remoto.ui.theme.RemotoTheme
import app.remoto.ui.theme.glass
import kotlin.math.roundToInt

/** Callbacks of the settings screen. [onPreviewHaptic] vibrates at a given intensity without saving it. */
data class SettingsActions(
    val onBack: () -> Unit = {},
    val onHapticIntensity: (Int) -> Unit = {},
    val onPreviewHaptic: (Int) -> Unit = {},
    val onVolumeKeys: (Boolean) -> Unit = {},
    val onLeftHanded: (Boolean) -> Unit = {},
    val onOneHanded: (Boolean) -> Unit = {},
    val onSkin: (ThemeSkin) -> Unit = {},
    val onAccent: (Long?) -> Unit = {},
    val onForgetAll: () -> Unit = {},
)

private val ThemeSkin.labelRes: Int
    get() = when (this) {
        ThemeSkin.SYSTEM -> R.string.skin_system
        ThemeSkin.AMOLED -> R.string.skin_amoled
        ThemeSkin.CLASSIC -> R.string.skin_classic
        ThemeSkin.MINIMAL -> R.string.skin_minimal
    }

private val accentNames = listOf(R.string.accent_periwinkle, R.string.accent_mint, R.string.accent_amber, R.string.accent_pink)

/** Settings (stateless). */
@Composable
fun SettingsScreen(state: SettingsUiState, actions: SettingsActions, modifier: Modifier = Modifier) {
    val settings = state.settings
    var confirmForget by rememberSaveable { mutableStateOf(false) }
    RemotoPage(modifier, onBack = actions.onBack, topLabel = "") {
        PageTitle(stringResource(R.string.settings_title))

        Section(stringResource(R.string.settings_section_feel)) {
            HapticSlider(settings.hapticIntensity, actions.onPreviewHaptic, actions.onHapticIntensity)
            ToggleRow(stringResource(R.string.settings_volume_keys), stringResource(R.string.settings_volume_keys_desc), settings.volumeKeysControlTv, actions.onVolumeKeys)
            ToggleRow(stringResource(R.string.settings_left_handed), stringResource(R.string.settings_left_handed_desc), settings.leftHandedMode, actions.onLeftHanded)
            ToggleRow(stringResource(R.string.settings_one_handed), stringResource(R.string.settings_one_handed_desc), settings.oneHandedMode, actions.onOneHanded)
        }

        Section(stringResource(R.string.settings_section_look)) {
            Label(stringResource(R.string.settings_accent))
            AccentSwatches(settings.accentColor, actions.onAccent)
            Label(stringResource(R.string.settings_skin))
            SkinChips(settings.themeSkin, actions.onSkin)
        }

        Section(stringResource(R.string.settings_section_tvs)) {
            Text(
                pluralStringResource(R.plurals.settings_saved_tvs, state.savedTvCount, state.savedTvCount),
                style = MaterialTheme.typography.bodyMedium,
                color = Remoto.colors.textSecondary,
            )
            PrimaryButton(
                text = stringResource(R.string.settings_forget_all),
                onClick = { confirmForget = true },
                modifier = Modifier.fillMaxWidth(),
                enabled = state.savedTvCount > 0,
                tone = ButtonTone.Danger,
            )
        }

        Text(
            stringResource(R.string.settings_about),
            style = MaterialTheme.typography.bodySmall,
            color = Remoto.colors.textSecondary,
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 8.dp),
        )
    }

    if (confirmForget) {
        AlertDialog(
            onDismissRequest = { confirmForget = false },
            icon = { Icon(Icons.Rounded.DeleteForever, contentDescription = null, tint = Remoto.colors.danger) },
            title = { Text(stringResource(R.string.settings_forget_title)) },
            text = { Text(stringResource(R.string.settings_forget_body)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmForget = false
                    actions.onForgetAll()
                }) { Text(stringResource(R.string.settings_forget_confirm), color = Remoto.colors.danger) }
            },
            dismissButton = { TextButton(onClick = { confirmForget = false }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
}

@Composable
private fun Section(title: String, content: @Composable ColumnScope.() -> Unit) {
    val colors = Remoto.colors
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            title,
            style = MaterialTheme.typography.labelMedium,
            color = colors.accent,
            modifier = Modifier.padding(start = 4.dp, top = 8.dp).semantics { heading() },
        )
        Column(
            Modifier
                .fillMaxWidth()
                .glass(RemotoShapes.Card, colors)
                .padding(horizontal = 18.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            content = content,
        )
    }
}

@Composable
private fun Label(text: String) {
    Text(text, style = MaterialTheme.typography.titleSmall, color = Remoto.colors.textPrimary)
}

@Composable
private fun HapticSlider(value: Int, onPreview: (Int) -> Unit, onCommit: (Int) -> Unit) {
    val colors = Remoto.colors
    var dragging by remember { mutableStateOf<Float?>(null) }
    var lastPreviewStep by remember { mutableFloatStateOf(-1f) }
    val shown = dragging ?: value.toFloat()
    val valueText = if (shown.roundToInt() == 0) stringResource(R.string.settings_haptics_off) else stringResource(R.string.settings_haptics_value, shown.roundToInt())
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.settings_haptics), style = MaterialTheme.typography.titleSmall, color = colors.textPrimary, modifier = Modifier.weight(1f))
            Text(valueText, style = MaterialTheme.typography.labelLarge, color = colors.accent)
        }
        val label = stringResource(R.string.settings_haptics)
        Slider(
            value = shown,
            onValueChange = { v ->
                dragging = v
                // Live preview vibration once per step.
                val step = (v / 10f).roundToInt().toFloat()
                if (step != lastPreviewStep) {
                    lastPreviewStep = step
                    onPreview(v.roundToInt())
                }
            },
            onValueChangeFinished = {
                dragging?.let { onCommit(it.roundToInt()) }
                dragging = null
                lastPreviewStep = -1f
            },
            valueRange = AppSettings.HAPTIC_RANGE.first.toFloat()..AppSettings.HAPTIC_RANGE.last.toFloat(),
            steps = 9,
            colors = SliderDefaults.colors(
                thumbColor = colors.accent,
                activeTrackColor = colors.accent,
                inactiveTrackColor = Color.White.copy(alpha = 0.12f),
                activeTickColor = colors.onAccent.copy(alpha = 0.4f),
                inactiveTickColor = Color.White.copy(alpha = 0.25f),
            ),
            modifier = Modifier.semantics { contentDescription = label; stateDescription = valueText },
        )
    }
}

@Composable
private fun ToggleRow(title: String, description: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    val colors = Remoto.colors
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .toggleable(value = checked, role = Role.Switch, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = colors.textPrimary)
            Text(description, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
        }
        Switch(
            checked = checked,
            onCheckedChange = null,
            colors = SwitchDefaults.colors(
                checkedThumbColor = colors.onAccent,
                checkedTrackColor = colors.accent,
                uncheckedThumbColor = colors.textSecondary,
                uncheckedTrackColor = Color.White.copy(alpha = 0.08f),
                uncheckedBorderColor = Color.White.copy(alpha = 0.2f),
            ),
        )
    }
}

@Composable
private fun AccentSwatches(current: Long?, onAccent: (Long?) -> Unit) {
    val systemAvailable = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    Row(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        RemotoPalette.AccentSwatches.forEachIndexed { index, argb ->
            val selected = current == argb || (current == null && index == 0)
            Swatch(stringResource(accentNames[index]), selected, onClick = { onAccent(argb) }) {
                drawCircle(Color(argb.toInt()))
            }
        }
        if (systemAvailable) {
            val selected = current == RemotoPalette.SYSTEM_ACCENT
            Swatch(stringResource(R.string.accent_system), selected, onClick = { onAccent(RemotoPalette.SYSTEM_ACCENT) }, icon = true) {
                drawCircle(Brush.sweepGradient(listOf(RemotoPalette.Periwinkle, RemotoPalette.Mint, RemotoPalette.Amber, RemotoPalette.Pink, RemotoPalette.Periwinkle)))
            }
        }
    }
}

@Composable
private fun Swatch(
    name: String,
    selected: Boolean,
    onClick: () -> Unit,
    icon: Boolean = false,
    draw: androidx.compose.ui.graphics.drawscope.DrawScope.() -> Unit,
) {
    val colors = Remoto.colors
    Box(
        Modifier
            .size(48.dp)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .semantics { contentDescription = name }
            .drawBehind {
                if (selected) drawCircle(colors.textPrimary, radius = size.minDimension / 2f - 1.dp.toPx(), style = Stroke(2.dp.toPx()))
            }
            .padding(6.dp)
            .drawBehind(draw),
        contentAlignment = Alignment.Center,
    ) {
        when {
            selected -> Icon(Icons.Rounded.Check, contentDescription = null, tint = colors.onAccent, modifier = Modifier.size(18.dp))
            icon -> Icon(Icons.Rounded.AutoAwesome, contentDescription = null, tint = colors.onAccent, modifier = Modifier.size(16.dp))
        }
    }
}

@Composable
private fun SkinChips(current: ThemeSkin, onSkin: (ThemeSkin) -> Unit) {
    val colors = Remoto.colors
    FlowRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ThemeSkin.entries.forEach { skin ->
            val selected = skin == current
            Box(
                Modifier
                    .heightIn(min = 48.dp)
                    .glass(
                        RemotoShapes.Pill,
                        colors,
                        fill = if (selected) colors.accent.copy(alpha = 0.18f) else colors.glass,
                        border = if (selected) colors.accent.copy(alpha = 0.6f) else colors.glassBorder,
                    )
                    .selectable(selected = selected, role = Role.RadioButton) { onSkin(skin) }
                    .padding(horizontal = 18.dp, vertical = 12.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(stringResource(skin.labelRes), style = MaterialTheme.typography.labelLarge, color = if (selected) colors.accent else colors.textPrimary)
            }
        }
    }
}

@Preview(name = "Settings", widthDp = 390, heightDp = 1100)
@Composable
private fun SettingsPreview() {
    RemotoTheme { SettingsScreen(SettingsUiState(AppSettings(), savedTvCount = 2), SettingsActions()) }
}
