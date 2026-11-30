package app.remoto.feature.devices

import android.text.format.DateUtils
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Lan
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import app.remoto.R
import app.remoto.core.haptics.HapticPattern
import app.remoto.core.model.DiscoveredTv
import app.remoto.core.model.DiscoverySource
import app.remoto.core.model.TvBrand
import app.remoto.core.model.TvDevice
import app.remoto.core.model.TvProtocol
import app.remoto.ui.components.ButtonTone
import app.remoto.ui.components.DashedButton
import app.remoto.ui.components.EntranceItem
import app.remoto.ui.components.FaceTv
import app.remoto.ui.components.GlassButton
import app.remoto.ui.components.GlassIconButton
import app.remoto.ui.components.GlassTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import app.remoto.ui.components.PageTitle
import app.remoto.ui.components.PillLabel
import app.remoto.ui.components.PrimaryButton
import app.remoto.ui.components.RemotoPage
import app.remoto.ui.components.ScanningSpinner
import app.remoto.ui.components.TvMood
import app.remoto.ui.components.animatedPressScale
import app.remoto.ui.components.pressTracking
import app.remoto.ui.components.rememberHapticPlayer
import app.remoto.ui.components.rememberPressState
import app.remoto.ui.theme.Remoto
import app.remoto.ui.theme.RemotoShapes
import app.remoto.ui.theme.RemotoTheme
import app.remoto.ui.theme.glass

/** Actions of the device list (one lambda bag keeps the stateless screen signature readable). */
data class DevicesActions(
    val onSelect: (String) -> Unit = {},
    val onAddDiscovered: (DiscoveredTv) -> Unit = {},
    val onAddManual: () -> Unit = {},
    /** "Aggiungi una TV": the brand picker. */
    val onAddTv: () -> Unit = {},
    val onOpenSettings: () -> Unit = {},
    val onRename: (String, String) -> Unit = { _, _ -> },
    val onSetIcon: (String, DeviceIcon) -> Unit = { _, _ -> },
    val onRepair: (String) -> Unit = {},
    val onDelete: (String) -> Unit = {},
    val onRescan: () -> Unit = {},
)

/** "Le tue TV": saved TVs, live discovery, add-by-IP and the privacy footer. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DevicesScreen(state: DevicesUiState, actions: DevicesActions, modifier: Modifier = Modifier) {
    var renameId by rememberSaveable { mutableStateOf<String?>(null) }
    var iconId by rememberSaveable { mutableStateOf<String?>(null) }
    var deleteId by rememberSaveable { mutableStateOf<String?>(null) }
    val colors = Remoto.colors

    RemotoPage(
        modifier,
        topActions = {
            GlassIconButton(Icons.Rounded.Settings, stringResource(R.string.devices_settings), actions.onOpenSettings)
        },
        topLabel = "",
    ) {
        EntranceItem(0) { PageTitle(stringResource(R.string.devices_title)) }

        if (state.isEmpty) {
            EntranceItem(1) { EmptyState() }
        }

        state.saved.forEachIndexed { index, device ->
            EntranceItem(index + 1) {
                SavedTvCard(
                    device = device,
                    highlighted = index == 0,
                    onClick = { actions.onSelect(device.id) },
                    onRename = { renameId = device.id },
                    onChangeIcon = { iconId = device.id },
                    onRepair = { actions.onRepair(device.id) },
                    onDelete = { deleteId = device.id },
                )
            }
        }

        if (!state.isEmpty && !state.isLoading) {
            DiscoveredSection(state, actions.onAddDiscovered, actions.onRescan)
        }

        EntranceItem(state.saved.size + 2) {
            PrimaryButton(
                text = stringResource(R.string.devices_add_tv),
                onClick = actions.onAddTv,
                modifier = Modifier.fillMaxWidth(),
                tone = if (state.saved.isEmpty()) ButtonTone.Accent else ButtonTone.AccentTint,
            )
        }
        DashedButton(
            text = stringResource(R.string.devices_add_manual),
            icon = Icons.Rounded.Add,
            onClick = actions.onAddManual,
            modifier = Modifier.fillMaxWidth(),
        )
        Text(
            stringResource(R.string.devices_privacy),
            style = MaterialTheme.typography.bodySmall,
            color = colors.textSecondary,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
        )
    }

    state.saved.firstOrNull { it.id == renameId }?.let { device ->
        RenameDialog(device.name, onDismiss = { renameId = null }) { name ->
            actions.onRename(device.id, name)
            renameId = null
        }
    }
    state.saved.firstOrNull { it.id == deleteId }?.let { device ->
        AlertDialog(
            onDismissRequest = { deleteId = null },
            title = { Text(stringResource(R.string.devices_delete_title, device.name)) },
            text = { Text(stringResource(R.string.devices_delete_body)) },
            confirmButton = {
                TextButton(onClick = {
                    actions.onDelete(device.id)
                    deleteId = null
                }) { Text(stringResource(R.string.devices_delete), color = colors.danger) }
            },
            dismissButton = { TextButton(onClick = { deleteId = null }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
    state.saved.firstOrNull { it.id == iconId }?.let { device ->
        ModalBottomSheet(onDismissRequest = { iconId = null }, containerColor = MaterialTheme.colorScheme.surfaceContainerHigh) {
            IconPicker(DeviceIcon.fromKey(device.iconKey)) { icon ->
                actions.onSetIcon(device.id, icon)
                iconId = null
            }
        }
    }
}

@Composable
private fun EmptyState() {
    Column(
        Modifier.fillMaxWidth().padding(vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        FaceTv(TvMood.SLEEPY, Modifier.widthIn(max = 240.dp).fillMaxWidth(0.66f))
        Text(
            stringResource(R.string.devices_empty_title),
            style = MaterialTheme.typography.titleLarge,
            color = Remoto.colors.textPrimary,
            textAlign = TextAlign.Center,
            modifier = Modifier.semantics { heading() },
        )
        Text(
            stringResource(R.string.devices_empty_body),
            style = MaterialTheme.typography.bodyLarge,
            color = Remoto.colors.textSecondary,
            textAlign = TextAlign.Center,
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SavedTvCard(
    device: TvDevice,
    highlighted: Boolean,
    onClick: () -> Unit,
    onRename: () -> Unit,
    onChangeIcon: () -> Unit,
    onRepair: () -> Unit,
    onDelete: () -> Unit,
) {
    val colors = Remoto.colors
    val haptics = rememberHapticPlayer()
    val press = rememberPressState()
    val scale by animatedPressScale(press, 0.97f)
    var menuOpen by remember { mutableStateOf(false) }
    val renameLabel = stringResource(R.string.devices_rename)
    val iconLabel = stringResource(R.string.devices_change_icon)
    val repairLabel = stringResource(R.string.devices_repair)
    val deleteLabel = stringResource(R.string.devices_delete)
    val line = brandModelLine(device.brand, device.model)
    val status = device.lastConnectedAt?.let {
        stringResource(
            R.string.devices_last_used,
            DateUtils.getRelativeTimeSpanString(it, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString().lowercase(),
        )
    } ?: stringResource(R.string.devices_never_used)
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
                fill = if (highlighted) colors.accent.copy(alpha = 0.08f) else colors.glass,
                border = if (highlighted) colors.accent.copy(alpha = 0.55f) else colors.glassBorder,
            )
            .pressTracking(press)
            .combinedClickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                role = Role.Button,
                onLongClick = {
                    haptics.play(HapticPattern.HEAVY)
                    menuOpen = true
                },
                onClick = {
                    haptics.play(HapticPattern.TAP)
                    onClick()
                },
            )
            .semantics {
                selected = highlighted
                customActions = listOf(
                    CustomAccessibilityAction(renameLabel) { onRename(); true },
                    CustomAccessibilityAction(iconLabel) { onChangeIcon(); true },
                    CustomAccessibilityAction(repairLabel) { onRepair(); true },
                    CustomAccessibilityAction(deleteLabel) { onDelete(); true },
                )
            }
            .padding(start = 16.dp, top = 16.dp, bottom = 16.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(
            Modifier
                .size(56.dp)
                .glass(RemotoShapes.Button, colors, fill = colors.accent.copy(alpha = 0.14f), border = colors.accent.copy(alpha = 0.3f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(DeviceIcon.fromKey(device.iconKey).vector, contentDescription = null, tint = colors.accent, modifier = Modifier.size(28.dp))
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    device.name,
                    style = MaterialTheme.typography.titleMedium,
                    color = colors.textPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (highlighted) {
                    Text(
                        stringResource(R.string.devices_current),
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.accent,
                        modifier = Modifier
                            .glass(RemotoShapes.Pill, colors, fill = colors.accent.copy(alpha = 0.14f), border = colors.accent.copy(alpha = 0f))
                            .padding(horizontal = 8.dp, vertical = 2.dp),
                    )
                }
            }
            if (line != null) Text(line, style = MaterialTheme.typography.bodyMedium, color = colors.textSecondary)
            Text(status, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
        }
        Box {
            GlassIconButton(
                Icons.Rounded.MoreVert,
                stringResource(R.string.devices_more_actions, device.name),
                onClick = { menuOpen = true },
                tone = ButtonTone.Ghost,
            )
            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                MenuItem(renameLabel, Icons.Rounded.Edit) { menuOpen = false; onRename() }
                MenuItem(iconLabel, Icons.Rounded.Palette) { menuOpen = false; onChangeIcon() }
                MenuItem(repairLabel, Icons.Rounded.Link) { menuOpen = false; onRepair() }
                MenuItem(deleteLabel, Icons.Rounded.Delete, colors.danger) { menuOpen = false; onDelete() }
            }
        }
    }
}

@Composable
private fun MenuItem(text: String, icon: androidx.compose.ui.graphics.vector.ImageVector, color: androidx.compose.ui.graphics.Color = Remoto.colors.textPrimary, onClick: () -> Unit) {
    DropdownMenuItem(
        text = { Text(text, color = color) },
        leadingIcon = { Icon(icon, contentDescription = null, tint = color) },
        onClick = onClick,
    )
}

@Composable
private fun DiscoveredSection(state: DevicesUiState, onAdd: (DiscoveredTv) -> Unit, onRescan: () -> Unit) {
    val colors = Remoto.colors
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            Modifier.fillMaxWidth().padding(top = 8.dp).heightIn(min = 48.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                stringResource(R.string.devices_found_title),
                style = MaterialTheme.typography.titleMedium,
                color = colors.textPrimary,
                modifier = Modifier.weight(1f).semantics { heading() },
            )
            AnimatedVisibility(state.isScanning, enter = fadeIn(), exit = fadeOut()) { ScanningSpinner() }
            if (!state.isScanning) {
                TextButton(onClick = onRescan) {
                    Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.size(6.dp))
                    Text(stringResource(R.string.devices_scan_again))
                }
            }
        }
        if (state.isScanning && state.discovered.isEmpty()) {
            Text(stringResource(R.string.devices_scanning), style = MaterialTheme.typography.bodyMedium, color = colors.textSecondary)
        } else if (state.discovered.isEmpty()) {
            Text(stringResource(R.string.devices_none_found), style = MaterialTheme.typography.bodyMedium, color = colors.textSecondary)
        }
        state.discovered.forEach { tv -> DiscoveredRow(tv) { onAdd(tv) } }
    }
}

/** A TV found on the network (or by IP) with an "Aggiungi" pill. */
@Composable
fun DiscoveredRow(tv: DiscoveredTv, onAdd: () -> Unit) {
    val colors = Remoto.colors
    Row(
        Modifier
            .fillMaxWidth()
            .glass(RemotoShapes.ButtonLarge, colors)
            .padding(start = 16.dp, end = 10.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(Icons.Rounded.Lan, contentDescription = null, tint = colors.textSecondary)
        Column(Modifier.weight(1f)) {
            Text(tv.name, style = MaterialTheme.typography.titleSmall, color = colors.textPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis)
            val line = listOfNotNull(brandModelLine(tv.brand, tv.model), tv.host).joinToString(" · ")
            Text(line, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
        }
        GlassButton(onClick = onAdd, modifier = Modifier.heightIn(min = 48.dp), shape = RemotoShapes.Pill, tone = ButtonTone.AccentTint) {
            PillLabel(stringResource(R.string.action_add), Icons.Rounded.Add)
        }
    }
}

@Composable
private fun RenameDialog(current: String, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var name by rememberSaveable { mutableStateOf(current) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.devices_rename_title)) },
        text = {
            GlassTextField(
                value = name,
                onValueChange = { name = it },
                label = stringResource(R.string.devices_name_label),
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { if (name.isNotBlank()) onConfirm(name) }),
            )
        },
        confirmButton = { TextButton(onClick = { onConfirm(name) }, enabled = name.isNotBlank()) { Text(stringResource(R.string.action_save)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@Composable
private fun IconPicker(selected: DeviceIcon, onPick: (DeviceIcon) -> Unit) {
    val colors = Remoto.colors
    Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(
            stringResource(R.string.devices_icon_sheet_title),
            style = MaterialTheme.typography.titleLarge,
            color = colors.textPrimary,
            modifier = Modifier.semantics { heading() },
        )
        LazyVerticalGrid(
            columns = GridCells.Fixed(3),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.heightIn(max = 400.dp),
        ) {
            items(DeviceIcon.entries) { icon ->
                val isSelected = icon == selected
                GlassButton(
                    onClick = { onPick(icon) },
                    modifier = Modifier.heightIn(min = 96.dp).semantics { this.selected = isSelected },
                    shape = RemotoShapes.ButtonLarge,
                    tone = if (isSelected) ButtonTone.AccentTint else ButtonTone.Glass,
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(8.dp)) {
                        Icon(icon.vector, contentDescription = null, modifier = Modifier.size(30.dp))
                        Spacer(Modifier.height(6.dp))
                        Text(stringResource(icon.labelRes), style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.Center)
                    }
                }
            }
        }
    }
}

private val previewSaved = listOf(
    TvDevice("1", "Soggiorno", "192.168.1.40", TvProtocol.ANDROID_TV_REMOTE_V2, TvBrand.SONY, model = "XR-55A80L", iconKey = "living_room", lastConnectedAt = System.currentTimeMillis() - 3_600_000),
    TvDevice("2", "Camera", "192.168.1.41", TvProtocol.FIRE_TV, TvBrand.AMAZON, model = "Fire TV Stick 4K", iconKey = "bedroom"),
)
private val previewFound = listOf(
    DiscoveredTv("BRAVIA XR", "192.168.1.50", TvProtocol.ANDROID_TV_REMOTE_V2, TvBrand.SONY, model = "XR-65A95L", source = DiscoverySource.MDNS),
)

@Preview(name = "Devices", widthDp = 390, heightDp = 844)
@Composable
private fun DevicesPreview() {
    RemotoTheme { DevicesScreen(DevicesUiState(previewSaved, previewFound, isScanning = true, isLoading = false), DevicesActions()) }
}

@Preview(name = "Devices · empty", widthDp = 390, heightDp = 844)
@Composable
private fun DevicesEmptyPreview() {
    RemotoTheme { DevicesScreen(DevicesUiState(isLoading = false), DevicesActions()) }
}
