package app.remoto.feature.macros

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.DeleteForever
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import app.remoto.R
import app.remoto.core.haptics.HapticPattern
import app.remoto.core.model.Macro
import app.remoto.core.model.TvDevice
import app.remoto.ui.components.ButtonTone
import app.remoto.ui.components.DashedButton
import app.remoto.ui.components.EntranceItem
import app.remoto.ui.components.GlassButton
import app.remoto.ui.components.GlassIconButton
import app.remoto.ui.components.PageTitle
import app.remoto.ui.components.RemotoPage
import app.remoto.ui.components.animatedPressScale
import app.remoto.ui.components.pressTracking
import app.remoto.ui.components.rememberHapticPlayer
import app.remoto.ui.components.rememberPressState
import app.remoto.ui.theme.Remoto
import app.remoto.ui.theme.RemotoShapes
import app.remoto.ui.theme.RemotoTheme
import app.remoto.ui.theme.glass

/** Callbacks of the scene list. */
data class MacroListActions(
    val onBack: () -> Unit = {},
    val onRun: (String) -> Unit = {},
    val onStop: () -> Unit = {},
    val onEdit: (String) -> Unit = {},
    val onNew: () -> Unit = {},
    val onAddTemplate: (MacroTemplate, String) -> Unit = { _, _ -> },
    val onDelete: (String) -> Unit = {},
    val onMove: (String, Int) -> Unit = { _, _ -> },
)

/** Scene list (stateless): cards with a play button and live progress, ready-made templates, "new scene". */
@Composable
fun MacroListScreen(state: MacroListUiState, actions: MacroListActions, modifier: Modifier = Modifier) {
    var deleteId by rememberSaveable { mutableStateOf<String?>(null) }
    RemotoPage(modifier, onBack = actions.onBack, topLabel = "") {
        EntranceItem(0) { PageTitle(stringResource(R.string.macros_title)) }
        EntranceItem(1) {
            Text(stringResource(R.string.macros_body), style = MaterialTheme.typography.bodyLarge, color = Remoto.colors.textSecondary)
        }
        if (state.loaded && state.macros.isEmpty()) {
            Text(stringResource(R.string.macros_empty), style = MaterialTheme.typography.bodyMedium, color = Remoto.colors.textSecondary)
        }
        state.macros.forEachIndexed { index, macro ->
            EntranceItem(2 + index.coerceAtMost(6)) {
                MacroCard(
                    macro = macro,
                    run = state.run.takeIf { it.activeMacroId == macro.id },
                    tvName = macro.deviceId?.let { id -> state.tvs.firstOrNull { it.id == id }?.name },
                    isFirst = index == 0,
                    isLast = index == state.macros.lastIndex,
                    actions = actions,
                    onAskDelete = { deleteId = macro.id },
                )
            }
        }
        DashedButton(stringResource(R.string.macros_new), Icons.Rounded.Add, actions.onNew, Modifier.fillMaxWidth())
        TemplateSection(actions.onAddTemplate)
    }
    state.macros.firstOrNull { it.id == deleteId }?.let { macro ->
        AlertDialog(
            onDismissRequest = { deleteId = null },
            icon = { Icon(Icons.Rounded.DeleteForever, contentDescription = null, tint = Remoto.colors.danger) },
            title = { Text(stringResource(R.string.macros_delete_title, macro.name)) },
            text = { Text(stringResource(R.string.macros_delete_body)) },
            confirmButton = {
                TextButton(onClick = {
                    actions.onDelete(macro.id)
                    deleteId = null
                }) { Text(stringResource(R.string.macros_delete), color = Remoto.colors.danger) }
            },
            dismissButton = { TextButton(onClick = { deleteId = null }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
}

@Composable
private fun TemplateSection(onAdd: (MacroTemplate, String) -> Unit) {
    val colors = Remoto.colors
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            stringResource(R.string.macros_templates),
            style = MaterialTheme.typography.labelMedium,
            color = colors.accent,
            modifier = Modifier.padding(start = 4.dp, top = 8.dp).semantics { heading() },
        )
        MacroTemplate.entries.forEach { template ->
            val name = stringResource(template.nameRes)
            val label = stringResource(R.string.macros_add_template, name)
            GlassButton(
                onClick = { onAdd(template, name) },
                modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp),
                shape = RemotoShapes.ButtonLarge,
                contentDescription = label,
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Icon(template.icon.vector, contentDescription = null, tint = colors.accent)
                    Column(Modifier.weight(1f)) {
                        Text(name, style = MaterialTheme.typography.titleSmall, color = colors.textPrimary)
                        Text(stringResource(template.descriptionRes), style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
                    }
                    Icon(Icons.Rounded.Add, contentDescription = null, tint = colors.textSecondary)
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MacroCard(
    macro: Macro,
    run: MacroRunState?,
    tvName: String?,
    isFirst: Boolean,
    isLast: Boolean,
    actions: MacroListActions,
    onAskDelete: () -> Unit,
) {
    val colors = Remoto.colors
    val haptics = rememberHapticPlayer()
    val press = rememberPressState()
    val scale by animatedPressScale(press, 0.97f)
    var menuOpen by remember { mutableStateOf(false) }
    val editLabel = stringResource(R.string.macros_edit)
    val upLabel = stringResource(R.string.macros_move_up)
    val downLabel = stringResource(R.string.macros_move_down)
    val deleteLabel = stringResource(R.string.macros_delete)
    val running = run is MacroRunState.Running
    Row(
        Modifier
            .fillMaxWidth()
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .glass(
                RemotoShapes.Card,
                colors,
                fill = if (running) colors.accent.copy(alpha = 0.08f) else colors.glass,
                border = if (running) colors.accent.copy(alpha = 0.55f) else colors.glassBorder,
            )
            .pressTracking(press)
            .combinedClickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                role = Role.Button,
                onClickLabel = editLabel,
                onLongClick = {
                    haptics.play(HapticPattern.HEAVY)
                    menuOpen = true
                },
                onClick = {
                    haptics.play(HapticPattern.TAP)
                    actions.onEdit(macro.id)
                },
            )
            .semantics {
                customActions = buildList {
                    if (!isFirst) add(CustomAccessibilityAction(upLabel) { actions.onMove(macro.id, -1); true })
                    if (!isLast) add(CustomAccessibilityAction(downLabel) { actions.onMove(macro.id, 1); true })
                    add(CustomAccessibilityAction(deleteLabel) { onAskDelete(); true })
                }
            }
            .padding(start = 16.dp, top = 14.dp, bottom = 14.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(
            Modifier
                .size(52.dp)
                .glass(RemotoShapes.Button, colors, fill = colors.accent.copy(alpha = 0.14f), border = colors.accent.copy(alpha = 0.3f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(MacroIcon.fromKey(macro.iconKey).vector, contentDescription = null, tint = colors.accent, modifier = Modifier.size(26.dp))
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(macro.name, style = MaterialTheme.typography.titleMedium, color = colors.textPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis)
            val steps = pluralStringResource(R.plurals.macros_steps, macro.steps.size, macro.steps.size)
            Text(
                "$steps · ${tvName ?: stringResource(R.string.macros_any_tv)}",
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
            )
            RunStatus(run)
        }
        RunButton(macro, run, actions)
        Box {
            GlassIconButton(
                Icons.Rounded.MoreVert,
                stringResource(R.string.macros_more_actions, macro.name),
                onClick = { menuOpen = true },
                tone = ButtonTone.Ghost,
            )
            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                DropdownMenuItem(text = { Text(editLabel) }, onClick = { menuOpen = false; actions.onEdit(macro.id) })
                if (!isFirst) DropdownMenuItem(text = { Text(upLabel) }, onClick = { menuOpen = false; actions.onMove(macro.id, -1) })
                if (!isLast) DropdownMenuItem(text = { Text(downLabel) }, onClick = { menuOpen = false; actions.onMove(macro.id, 1) })
                DropdownMenuItem(text = { Text(deleteLabel, color = colors.danger) }, onClick = { menuOpen = false; onAskDelete() })
            }
        }
    }
}

/** "Passo 2 di 4" / "Aspetto la TV…" / "Fatto!" / the error, announced politely to TalkBack. */
@Composable
fun RunStatus(run: MacroRunState?, modifier: Modifier = Modifier) {
    val colors = Remoto.colors
    val text = when (run) {
        is MacroRunState.Running ->
            if (run.waitingForTv) stringResource(R.string.macros_waiting_tv) else stringResource(R.string.macros_running_step, run.stepIndex + 1, run.stepCount)
        is MacroRunState.Done -> stringResource(R.string.macros_done)
        is MacroRunState.Failed -> stringResource(R.string.macros_failed, stringResource(run.error.messageRes))
        else -> null
    }
    if (text != null) {
        Text(
            text,
            style = MaterialTheme.typography.labelMedium,
            color = if (run is MacroRunState.Failed) colors.warning else colors.accent,
            modifier = modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
    }
}

/** Play button; while running a progress ring with stop; a check / warning briefly after. */
@Composable
fun RunButton(macro: Macro, run: MacroRunState?, actions: MacroListActions) {
    val runLabel = stringResource(R.string.macros_run, macro.name)
    val stopLabel = stringResource(R.string.macros_stop, macro.name)
    AnimatedContent(
        targetState = run?.let { it::class },
        transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(120)) },
        label = "runButton",
    ) { kind ->
        when (kind) {
            MacroRunState.Running::class -> GlassButton(
                onClick = actions.onStop,
                modifier = Modifier.size(52.dp),
                shape = RemotoShapes.Pill,
                tone = ButtonTone.AccentTint,
                contentDescription = stopLabel,
            ) {
                ProgressRing((run as? MacroRunState.Running)?.progress ?: 0f, 44.dp) {
                    Icon(Icons.Rounded.Stop, contentDescription = null, modifier = Modifier.size(20.dp))
                }
            }
            else -> GlassButton(
                onClick = { actions.onRun(macro.id) },
                modifier = Modifier.size(52.dp),
                shape = RemotoShapes.Pill,
                tone = ButtonTone.Accent,
                haptic = HapticPattern.CONFIRM,
                contentDescription = runLabel,
            ) {
                val icon = when (kind) {
                    MacroRunState.Done::class -> Icons.Rounded.Check
                    MacroRunState.Failed::class -> Icons.Rounded.WarningAmber
                    else -> Icons.Rounded.PlayArrow
                }
                Icon(icon, contentDescription = null, modifier = Modifier.size(26.dp))
            }
        }
    }
}

@Preview(name = "Scenes", widthDp = 390, heightDp = 900)
@Composable
private fun MacroListPreview() {
    val macros = MacroTemplate.entries.mapIndexed { i, t -> t.toMacro(t.name.lowercase(), id = "m$i") }
    RemotoTheme {
        MacroListScreen(
            MacroListUiState(
                macros = macros,
                run = MacroRunState.Running("m0", "x", 1, 4),
                tvs = listOf(TvDevice("tv", "Soggiorno", "1.2.3.4", app.remoto.core.model.TvProtocol.SONY_BRAVIA)),
                loaded = true,
            ),
            MacroListActions(),
        )
    }
}
