package app.remoto.feature.sleep

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.remoto.R
import app.remoto.core.data.sleep.SleepTimerState
import app.remoto.feature.macros.RemotoSlider
import app.remoto.ui.components.ButtonTone
import app.remoto.ui.components.PrimaryButton
import app.remoto.ui.theme.Remoto
import app.remoto.ui.theme.RemotoShapes
import app.remoto.ui.theme.glass
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

/** Minutes left on [timer], refreshed every 15 s while shown; `null` without a timer. */
@Composable
fun rememberMinutesLeft(timer: SleepTimerState?): Int? {
    if (timer == null) return null
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(timer.endsAt) {
        while (true) {
            now = System.currentTimeMillis()
            delay(15_000)
        }
    }
    return SleepTimerPlan.minutesLeft(timer.endsAt, now)
}

/**
 * Remote's timer chip: "Timer" (opens the sheet), or "Si spegne tra 23 min" with a cancel button while a timer runs.
 */
@Composable
fun SleepTimerChip(timer: SleepTimerState?, onOpen: () -> Unit, onCancel: () -> Unit, modifier: Modifier = Modifier) {
    val colors = Remoto.colors
    val left = rememberMinutesLeft(timer)
    Row(
        modifier
            .heightIn(min = 48.dp)
            .glass(
                RemotoShapes.Pill,
                colors,
                fill = if (left != null) colors.accent.copy(alpha = 0.14f) else colors.glass,
                border = if (left != null) colors.accent.copy(alpha = 0.45f) else colors.glassBorder,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val openLabel = if (left != null) stringResource(R.string.sleep_remaining_cd, left) else stringResource(R.string.sleep_title)
        Row(
            Modifier
                .heightIn(min = 48.dp)
                .clickable(role = Role.Button, onClick = onOpen)
                .semantics(mergeDescendants = true) { contentDescription = openLabel }
                .padding(start = 14.dp, end = if (left != null) 4.dp else 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(Icons.Rounded.Bedtime, contentDescription = null, tint = if (left != null) colors.accent else colors.textPrimary, modifier = Modifier.size(20.dp))
            Text(
                if (left != null) stringResource(R.string.sleep_active, left) else stringResource(R.string.sleep_chip),
                style = MaterialTheme.typography.labelLarge,
                color = if (left != null) colors.accent else colors.textPrimary,
                maxLines = 1,
            )
        }
        if (left != null) {
            val cancelLabel = stringResource(R.string.sleep_cancel)
            Box(
                Modifier
                    .size(48.dp)
                    .clickable(role = Role.Button, onClick = onCancel)
                    .semantics { contentDescription = cancelLabel },
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Rounded.Close, contentDescription = null, tint = colors.accent, modifier = Modifier.size(18.dp))
            }
        }
    }
}

/** Bottom-sheet content: presets, custom minutes, fade option, start / cancel. */
@Composable
fun SleepTimerSheet(
    deviceName: String,
    timer: SleepTimerState?,
    fadePreference: Boolean,
    onStart: (minutes: Int, fade: Boolean) -> Unit,
    onCancel: () -> Unit,
) {
    val colors = Remoto.colors
    var minutes by rememberSaveable { mutableStateOf(30) }
    var custom by rememberSaveable { mutableStateOf(false) }
    var customValue by rememberSaveable { mutableFloatStateOf(120f) }
    var fade by rememberSaveable { mutableStateOf(fadePreference) }
    val left = rememberMinutesLeft(timer)
    Column(
        Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
            .padding(bottom = 16.dp)
            .navigationBarsPadding(),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Text(stringResource(R.string.sleep_title), style = MaterialTheme.typography.titleLarge, color = colors.textPrimary, modifier = Modifier.semantics { heading() })
        if (left != null) {
            Text(stringResource(R.string.sleep_active, left), style = MaterialTheme.typography.titleMedium, color = colors.accent)
            PrimaryButton(stringResource(R.string.sleep_cancel), onCancel, Modifier.fillMaxWidth(), tone = ButtonTone.Danger)
        }
        Text(stringResource(R.string.sleep_body, deviceName), style = MaterialTheme.typography.bodyLarge, color = colors.textSecondary)
        FlowRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SleepTimerPlan.PRESETS.forEach { preset ->
                Choice(stringResource(R.string.sleep_minutes, preset), !custom && minutes == preset) {
                    custom = false
                    minutes = preset
                }
            }
            Choice(stringResource(R.string.sleep_custom), custom) { custom = true }
        }
        if (custom) {
            val text = stringResource(R.string.sleep_custom_value, customValue.roundToInt())
            Text(text, style = MaterialTheme.typography.titleMedium, color = colors.accent)
            // 5-minute steps from 5 to 240.
            RemotoSlider(customValue, { customValue = (it / 5f).roundToInt() * 5f }, 5f..240f, steps = 46, description = text)
        }
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 56.dp)
                .toggleable(value = fade, role = Role.Switch, onValueChange = { fade = it }),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.sleep_fade), style = MaterialTheme.typography.titleSmall, color = colors.textPrimary)
                Text(stringResource(R.string.sleep_fade_desc), style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
            }
            Switch(
                checked = fade,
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
        PrimaryButton(
            stringResource(R.string.sleep_start),
            { onStart(if (custom) customValue.roundToInt() else minutes, fade) },
            Modifier.fillMaxWidth(),
        )
        Text(stringResource(R.string.sleep_note), style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
    }
}

@Composable
private fun Choice(label: String, selected: Boolean, onClick: () -> Unit) {
    val colors = Remoto.colors
    Box(
        Modifier
            .heightIn(min = 48.dp)
            .glass(
                RemotoShapes.Pill,
                colors,
                fill = if (selected) colors.accent.copy(alpha = 0.18f) else colors.glass,
                border = if (selected) colors.accent.copy(alpha = 0.6f) else colors.glassBorder,
            )
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = MaterialTheme.typography.labelLarge, color = if (selected) colors.accent else colors.textPrimary)
    }
}
