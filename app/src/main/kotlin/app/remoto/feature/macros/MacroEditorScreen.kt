package app.remoto.feature.macros

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteForever
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import app.remoto.R
import app.remoto.core.input.contentDescriptionRes
import app.remoto.core.model.KnownApp
import app.remoto.core.model.MacroStep
import app.remoto.core.model.RemoteKey
import app.remoto.ui.components.ButtonTone
import app.remoto.ui.components.DashedButton
import app.remoto.ui.components.GlassButton
import app.remoto.ui.components.GlassIconButton
import app.remoto.ui.components.GlassTextField
import app.remoto.ui.components.PageTitle
import app.remoto.ui.components.PrimaryButton
import app.remoto.ui.components.RemotoPage
import app.remoto.ui.theme.Remoto
import app.remoto.ui.theme.RemotoShapes
import app.remoto.ui.theme.RemotoTheme
import app.remoto.ui.theme.glass
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/** Callbacks of the scene editor. */
data class MacroEditorActions(
    val onBack: () -> Unit = {},
    val onName: (String) -> Unit = {},
    val onIcon: (String) -> Unit = {},
    val onDevice: (String?) -> Unit = {},
    val onAddStep: (MacroStep) -> Unit = {},
    val onReplaceStep: (Int, MacroStep) -> Unit = { _, _ -> },
    val onRemoveStep: (Int) -> Unit = {},
    val onMoveStep: (Int, Int) -> Unit = { _, _ -> },
    val onTry: () -> Unit = {},
    val onStop: () -> Unit = {},
    val onSave: () -> Unit = {},
    val onDelete: () -> Unit = {},
)

/** Keys a "press a key" step can use (power has its own steps). */
internal val MacroKeys: List<RemoteKey> = listOf(
    RemoteKey.OK, RemoteKey.UP, RemoteKey.DOWN, RemoteKey.LEFT, RemoteKey.RIGHT, RemoteKey.BACK, RemoteKey.HOME, RemoteKey.MENU,
    RemoteKey.PLAY_PAUSE, RemoteKey.PLAY, RemoteKey.PAUSE, RemoteKey.STOP, RemoteKey.REWIND, RemoteKey.FAST_FORWARD,
    RemoteKey.VOLUME_UP, RemoteKey.VOLUME_DOWN, RemoteKey.MUTE, RemoteKey.CHANNEL_UP, RemoteKey.CHANNEL_DOWN,
    RemoteKey.DIGIT_1, RemoteKey.DIGIT_2, RemoteKey.DIGIT_3, RemoteKey.DIGIT_4, RemoteKey.DIGIT_5, RemoteKey.DIGIT_6,
    RemoteKey.DIGIT_7, RemoteKey.DIGIT_8, RemoteKey.DIGIT_9, RemoteKey.DIGIT_0,
    RemoteKey.INPUT, RemoteKey.INFO, RemoteKey.GUIDE, RemoteKey.SETTINGS, RemoteKey.SEARCH, RemoteKey.CAPTIONS,
    RemoteKey.RED, RemoteKey.GREEN, RemoteKey.YELLOW, RemoteKey.BLUE, RemoteKey.ENTER,
)

/** Scene editor (stateless): name, icon, target TV, steps (add / edit / reorder / delete), try, save. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MacroEditorScreen(state: MacroEditorUiState, actions: MacroEditorActions, modifier: Modifier = Modifier) {
    val draft = state.draft
    val colors = Remoto.colors
    // -1 = add a new step; an index = edit that step; null = sheet closed.
    var sheetFor by rememberSaveable { mutableStateOf<Int?>(null) }
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    RemotoPage(
        modifier,
        onBack = actions.onBack,
        topLabel = "",
        topActions = {
            if (!state.isNew) {
                GlassIconButton(Icons.Rounded.DeleteOutline, stringResource(R.string.editor_delete), onClick = { confirmDelete = true }, tone = ButtonTone.Ghost)
            }
        },
    ) {
        PageTitle(stringResource(if (state.isNew) R.string.editor_title_new else R.string.editor_title_edit))
        GlassTextField(draft.name, actions.onName, stringResource(R.string.editor_name))

        SectionLabel(stringResource(R.string.editor_icon))
        FlowRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            MacroIcon.entries.forEach { icon ->
                val selected = icon.key == draft.iconKey || (icon == MacroIcon.PLAY && MacroIcon.entries.none { it.key == draft.iconKey })
                val label = stringResource(icon.labelRes)
                Box(
                    Modifier
                        .size(52.dp)
                        .glass(
                            RemotoShapes.Button,
                            colors,
                            fill = if (selected) colors.accent.copy(alpha = 0.2f) else colors.glass,
                            border = if (selected) colors.accent.copy(alpha = 0.7f) else colors.glassBorder,
                        )
                        .selectable(selected, role = Role.RadioButton) { actions.onIcon(icon.key) }
                        .semantics { contentDescription = label },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(icon.vector, contentDescription = null, tint = if (selected) colors.accent else colors.textPrimary)
                }
            }
        }

        if (state.tvs.size > 1 || draft.deviceId != null) {
            SectionLabel(stringResource(R.string.editor_tv))
            FlowRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ChoiceChip(stringResource(R.string.macros_any_tv), draft.deviceId == null) { actions.onDevice(null) }
                state.tvs.forEach { tv -> ChoiceChip(tv.name, draft.deviceId == tv.id) { actions.onDevice(tv.id) } }
            }
        }

        SectionLabel(stringResource(R.string.editor_steps))
        if (draft.steps.isEmpty()) {
            Text(stringResource(R.string.editor_no_steps), style = MaterialTheme.typography.bodyMedium, color = colors.textSecondary)
        }
        val running = state.run as? MacroRunState.Running
        draft.steps.forEachIndexed { index, step ->
            StepRow(
                index = index,
                step = step,
                count = draft.steps.size,
                active = running?.stepIndex == index,
                onEdit = { if (step.kind.hasParameters) sheetFor = index },
                onMove = { actions.onMoveStep(index, it) },
                onRemove = { actions.onRemoveStep(index) },
            )
        }
        if (state.canAddStep) {
            DashedButton(stringResource(R.string.editor_add_step), Icons.Rounded.Add, { sheetFor = -1 }, Modifier.fillMaxWidth())
        }
        RunStatus(state.run)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            val isRunning = state.run is MacroRunState.Running
            GlassButton(
                onClick = if (isRunning) actions.onStop else actions.onTry,
                modifier = Modifier.weight(1f).heightIn(min = 56.dp),
                shape = RemotoShapes.Pill,
                enabled = draft.steps.isNotEmpty(),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(if (isRunning) Icons.Rounded.Stop else Icons.Rounded.PlayArrow, contentDescription = null)
                    Text(
                        if (isRunning) stringResource(R.string.macros_stop, "").trim() else stringResource(R.string.editor_try),
                        style = MaterialTheme.typography.titleSmall,
                        color = colors.textPrimary,
                    )
                }
            }
            PrimaryButton(stringResource(R.string.action_save), actions.onSave, Modifier.weight(1f), enabled = state.canSave)
        }
    }

    sheetFor?.let { target ->
        val initial = draft.steps.getOrNull(target)
        ModalBottomSheet(
            onDismissRequest = { sheetFor = null },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        ) {
            StepSheet(
                initial = initial,
                onDone = { step ->
                    if (initial == null) actions.onAddStep(step) else actions.onReplaceStep(target, step)
                    sheetFor = null
                },
            )
        }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            icon = { Icon(Icons.Rounded.DeleteForever, contentDescription = null, tint = colors.danger) },
            title = { Text(stringResource(R.string.macros_delete_title, draft.name)) },
            text = { Text(stringResource(R.string.macros_delete_body)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    actions.onDelete()
                }) { Text(stringResource(R.string.macros_delete), color = colors.danger) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelMedium,
        color = Remoto.colors.accent,
        modifier = Modifier.padding(start = 4.dp, top = 6.dp).semantics { heading() },
    )
}

@Composable
private fun ChoiceChip(label: String, selected: Boolean, onClick: () -> Unit) {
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
            .padding(horizontal = 16.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = MaterialTheme.typography.labelLarge, color = if (selected) colors.accent else colors.textPrimary)
    }
}

@Composable
private fun StepRow(
    index: Int,
    step: MacroStep,
    count: Int,
    active: Boolean,
    onEdit: () -> Unit,
    onMove: (Int) -> Unit,
    onRemove: () -> Unit,
) {
    val colors = Remoto.colors
    val label = step.label()
    val upLabel = stringResource(R.string.macros_move_up)
    val downLabel = stringResource(R.string.macros_move_down)
    val removeLabel = stringResource(R.string.editor_remove_step)
    val description = stringResource(R.string.editor_step_number, index + 1, label)
    Row(
        Modifier
            .fillMaxWidth()
            .glass(
                RemotoShapes.ButtonLarge,
                colors,
                fill = if (active) colors.accent.copy(alpha = 0.12f) else colors.glass,
                border = if (active) colors.accent.copy(alpha = 0.6f) else colors.glassBorder,
            )
            .semantics(mergeDescendants = true) {
                contentDescription = description
                customActions = buildList {
                    if (index > 0) add(CustomAccessibilityAction(upLabel) { onMove(-1); true })
                    if (index < count - 1) add(CustomAccessibilityAction(downLabel) { onMove(1); true })
                    add(CustomAccessibilityAction(removeLabel) { onRemove(); true })
                }
            }
            .padding(start = 12.dp, top = 6.dp, bottom = 6.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            Modifier.size(32.dp).glass(RemotoShapes.Pill, colors, fill = colors.accent.copy(alpha = 0.16f), border = Color.Transparent),
            contentAlignment = Alignment.Center,
        ) {
            Text("${index + 1}", style = MaterialTheme.typography.labelLarge, color = colors.accent)
        }
        val editable = step.kind.hasParameters
        Row(
            Modifier
                .weight(1f)
                .heightIn(min = 48.dp)
                .then(if (editable) Modifier.selectable(false, role = Role.Button, onClick = onEdit) else Modifier)
                .padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            StepIcon(step, Modifier.size(20.dp))
            Text(label, style = MaterialTheme.typography.bodyLarge, color = colors.textPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        GlassIconButton(Icons.Rounded.KeyboardArrowUp, upLabel, onClick = { onMove(-1) }, tone = ButtonTone.Ghost, modifier = Modifier.alphaIf(index > 0))
        GlassIconButton(Icons.Rounded.KeyboardArrowDown, downLabel, onClick = { onMove(1) }, tone = ButtonTone.Ghost, modifier = Modifier.alphaIf(index < count - 1))
        GlassIconButton(Icons.Rounded.Close, removeLabel, onClick = onRemove, tone = ButtonTone.Ghost)
    }
}

/** Dims the up/down arrow that has nowhere to go (it stays a no-op target rather than shifting the layout). */
private fun Modifier.alphaIf(enabled: Boolean): Modifier = if (enabled) this else this.alpha(0.3f)

/**
 * Bottom-sheet content to create or edit one step: first the kind, then its values (key + repeats, app, volume, wait,
 * text). Steps without values (power on / off) are added right away.
 */
@Composable
fun StepSheet(initial: MacroStep?, onDone: (MacroStep) -> Unit) {
    var kind by rememberSaveable { mutableStateOf(initial?.kind) }
    Column(
        Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
            .padding(bottom = 16.dp)
            .navigationBarsPadding(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        val current = kind
        if (current == null) {
            SheetTitle(stringResource(R.string.editor_step_type_title))
            StepKind.entries.forEach { k ->
                GlassButton(
                    onClick = {
                        when (k) {
                            StepKind.POWER_ON -> onDone(MacroStep.PowerOn)
                            StepKind.POWER_OFF -> onDone(MacroStep.PowerOff)
                            else -> kind = k
                        }
                    },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
                    shape = RemotoShapes.ButtonLarge,
                ) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        Icon(k.icon, contentDescription = null, tint = Remoto.colors.accent)
                        Text(stringResource(k.labelRes), style = MaterialTheme.typography.titleSmall, color = Remoto.colors.textPrimary)
                    }
                }
            }
        } else {
            SheetTitle(stringResource(current.labelRes))
            when (current) {
                StepKind.KEY -> KeyEditor(initial as? MacroStep.Key, onDone)
                StepKind.APP -> AppEditor(onDone)
                StepKind.VOLUME -> VolumeEditor((initial as? MacroStep.SetVolume)?.level ?: 20, onDone)
                StepKind.WAIT -> WaitEditor((initial as? MacroStep.Wait)?.ms ?: 3_000, onDone)
                StepKind.TEXT -> TextEditor((initial as? MacroStep.Text)?.text.orEmpty(), onDone)
                StepKind.POWER_ON, StepKind.POWER_OFF -> Unit
            }
        }
    }
}

@Composable
private fun SheetTitle(text: String) {
    Text(text, style = MaterialTheme.typography.titleLarge, color = Remoto.colors.textPrimary, modifier = Modifier.semantics { heading() })
}

@Composable
private fun ColumnScope.KeyEditor(initial: MacroStep.Key?, onDone: (MacroStep) -> Unit) {
    var key by rememberSaveable { mutableStateOf(initial?.key ?: RemoteKey.OK) }
    var repeat by rememberSaveable { mutableIntStateOf(initial?.repeat ?: 1) }
    SectionLabel(stringResource(R.string.editor_pick_key))
    FlowRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        MacroKeys.forEach { k -> ChoiceChip(stringResource(k.contentDescriptionRes), k == key) { key = k } }
    }
    Stepper(stringResource(R.string.editor_repeat, repeat), onLess = { repeat = (repeat - 1).coerceAtLeast(1) }, onMore = { repeat = (repeat + 1).coerceAtMost(10) })
    PrimaryButton(stringResource(R.string.action_done), { onDone(MacroStep.Key(key, repeat)) }, Modifier.fillMaxWidth())
}

@Composable
private fun AppEditor(onDone: (MacroStep) -> Unit) {
    SectionLabel(stringResource(R.string.editor_pick_app))
    KnownApp.entries.forEach { app ->
        GlassButton(
            onClick = { onDone(MacroStep.LaunchApp(app)) },
            modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
            shape = RemotoShapes.ButtonLarge,
        ) {
            Text(
                app.displayName,
                style = MaterialTheme.typography.titleSmall,
                color = Remoto.colors.textPrimary,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp),
            )
        }
    }
}

@Composable
private fun VolumeEditor(initial: Int, onDone: (MacroStep) -> Unit) {
    var level by rememberSaveable { mutableFloatStateOf(initial.toFloat()) }
    val text = stringResource(R.string.editor_volume_value, level.roundToInt())
    Text(text, style = MaterialTheme.typography.titleMedium, color = Remoto.colors.accent)
    RemotoSlider(level, { level = it }, 0f..100f, steps = 19, description = text)
    PrimaryButton(stringResource(R.string.action_done), { onDone(MacroStep.SetVolume(level.roundToInt())) }, Modifier.fillMaxWidth())
}

@Composable
private fun WaitEditor(initialMs: Long, onDone: (MacroStep) -> Unit) {
    // 0.5 s steps up to 30 s.
    var halfSeconds by rememberSaveable { mutableFloatStateOf((initialMs / 500f).coerceIn(1f, 60f)) }
    val ms = (halfSeconds.roundToInt() * 500L)
    val text = stringResource(R.string.editor_wait_value, formatSeconds(ms))
    Text(text, style = MaterialTheme.typography.titleMedium, color = Remoto.colors.accent)
    RemotoSlider(halfSeconds, { halfSeconds = it }, 1f..60f, steps = 58, description = text)
    PrimaryButton(stringResource(R.string.action_done), { onDone(MacroStep.Wait((halfSeconds * 500).roundToLong().coerceIn(500, 30_000))) }, Modifier.fillMaxWidth())
}

@Composable
private fun TextEditor(initial: String, onDone: (MacroStep) -> Unit) {
    var text by rememberSaveable { mutableStateOf(initial) }
    GlassTextField(
        text,
        { text = it.take(MacroStep.MAX_TEXT) },
        stringResource(R.string.editor_text_label),
        keyboardOptions = KeyboardOptions.Default,
    )
    PrimaryButton(stringResource(R.string.action_done), { onDone(MacroStep.Text(text)) }, Modifier.fillMaxWidth(), enabled = text.isNotEmpty())
}

@Composable
private fun Stepper(label: String, onLess: () -> Unit, onMore: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(label, style = MaterialTheme.typography.titleSmall, color = Remoto.colors.textPrimary, modifier = Modifier.weight(1f))
        GlassIconButton(Icons.Rounded.KeyboardArrowDown, stringResource(R.string.editor_less), onLess)
        GlassIconButton(Icons.Rounded.KeyboardArrowUp, stringResource(R.string.editor_more), onMore)
    }
}

/** Accent slider with a TalkBack label. */
@Composable
fun RemotoSlider(value: Float, onChange: (Float) -> Unit, range: ClosedFloatingPointRange<Float>, steps: Int, description: String) {
    val colors = Remoto.colors
    Slider(
        value = value,
        onValueChange = onChange,
        valueRange = range,
        steps = steps,
        colors = SliderDefaults.colors(
            thumbColor = colors.accent,
            activeTrackColor = colors.accent,
            inactiveTrackColor = Color.White.copy(alpha = 0.12f),
            activeTickColor = Color.Transparent,
            inactiveTickColor = Color.Transparent,
        ),
        modifier = Modifier.semantics { stateDescription = description },
    )
}

@Preview(name = "Scene editor", widthDp = 390, heightDp = 1000)
@Composable
private fun MacroEditorPreview() {
    RemotoTheme {
        MacroEditorScreen(
            MacroEditorUiState(
                MacroDraft("m", "Serata film", "movie", null, MacroTemplate.MOVIE_NIGHT.steps),
                isNew = false,
                loaded = true,
            ),
            MacroEditorActions(),
        )
    }
}
