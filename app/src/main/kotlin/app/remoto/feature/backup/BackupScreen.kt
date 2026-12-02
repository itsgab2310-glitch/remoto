package app.remoto.feature.backup

import android.content.ActivityNotFoundException
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.SettingsBackupRestore
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.remoto.R
import app.remoto.core.data.backup.BackupContents
import app.remoto.core.data.backup.BackupKind
import app.remoto.ui.components.ButtonTone
import app.remoto.ui.components.PageTitle
import app.remoto.ui.components.PrimaryButton
import app.remoto.ui.components.RemotoPage
import app.remoto.ui.components.TintedCard
import app.remoto.ui.components.WarningCard
import app.remoto.ui.theme.Remoto
import app.remoto.ui.theme.RemotoShapes
import app.remoto.ui.theme.RemotoTheme
import app.remoto.ui.theme.glass
import java.text.DateFormat
import java.util.Date

/** Callbacks of the backup screen. */
data class BackupActions(
    val onBack: () -> Unit = {},
    val onExport: () -> Unit = {},
    val onImport: () -> Unit = {},
    val onShareScenes: () -> Unit = {},
    val onMode: (RestoreMode) -> Unit = {},
    val onConfirmRestore: () -> Unit = {},
    val onDismissPreview: () -> Unit = {},
)

/** Navigation entry: wires the Storage Access Framework pickers and the share sheet to [BackupViewModel]. */
@Composable
fun BackupRoute(onBack: () -> Unit, vm: BackupViewModel = hiltViewModel()) {
    val context = LocalContext.current
    val state by vm.uiState.collectAsStateWithLifecycle()
    val fileName = stringResource(R.string.backup_file_name)
    val create = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        uri?.let(vm::exportTo)
    }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let(vm::importFrom)
    }
    LaunchedEffect(vm) {
        vm.events.collect { event ->
            when (event) {
                is BackupEvent.Share -> try {
                    context.startActivity(event.intent)
                } catch (_: ActivityNotFoundException) {
                    // No app can receive files: nothing sensible to do.
                }
            }
        }
    }
    BackupScreen(
        state = state,
        actions = BackupActions(
            onBack = onBack,
            onExport = { runCatching { create.launch(fileName) } },
            onImport = { runCatching { open.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) } },
            onShareScenes = vm::shareScenes,
            onMode = vm::setMode,
            onConfirmRestore = vm::confirmRestore,
            onDismissPreview = vm::dismissPreview,
        ),
    )
}

/** Backup and restore (stateless). */
@Composable
fun BackupScreen(state: BackupUiState, actions: BackupActions, modifier: Modifier = Modifier) {
    val colors = Remoto.colors
    RemotoPage(modifier, onBack = actions.onBack, topLabel = "") {
        PageTitle(stringResource(R.string.backup_title))
        Text(stringResource(R.string.backup_body), style = MaterialTheme.typography.bodyLarge, color = colors.textSecondary)
        state.message?.let { message ->
            if (message.isError) {
                WarningCard(stringResource(message.textRes))
            } else {
                TintedCard(colors.success, Icons.Rounded.CheckCircle) {
                    Text(stringResource(message.textRes), style = MaterialTheme.typography.bodyMedium, color = colors.textPrimary)
                }
            }
        }
        ActionCard(
            Icons.Rounded.FileDownload,
            stringResource(R.string.backup_export_title),
            stringResource(R.string.backup_export_desc),
            stringResource(R.string.backup_export_action),
            enabled = !state.busy,
            onClick = actions.onExport,
        )
        ActionCard(
            Icons.Rounded.FileUpload,
            stringResource(R.string.backup_import_title),
            stringResource(R.string.backup_import_desc),
            stringResource(R.string.backup_import_action),
            enabled = !state.busy,
            onClick = actions.onImport,
        )
        ActionCard(
            Icons.Rounded.Share,
            stringResource(R.string.backup_scenes_title),
            stringResource(R.string.backup_scenes_desc),
            stringResource(R.string.backup_scenes_action),
            enabled = !state.busy,
            onClick = actions.onShareScenes,
        )
        TintedCard(colors.accent, Icons.Rounded.Lock) {
            Text(stringResource(R.string.backup_security), style = MaterialTheme.typography.bodyMedium, color = colors.textPrimary)
        }
    }
    state.pending?.let { contents -> PreviewDialog(contents, state.mode, actions) }
}

@Composable
private fun ActionCard(icon: ImageVector, title: String, description: String, action: String, enabled: Boolean, onClick: () -> Unit) {
    val colors = Remoto.colors
    Column(
        Modifier
            .fillMaxWidth()
            .glass(RemotoShapes.Card, colors)
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(icon, contentDescription = null, tint = colors.accent)
            Text(title, style = MaterialTheme.typography.titleMedium, color = colors.textPrimary, modifier = Modifier.semantics { heading() })
        }
        Text(description, style = MaterialTheme.typography.bodyMedium, color = colors.textSecondary)
        PrimaryButton(action, onClick, Modifier.fillMaxWidth(), enabled = enabled, tone = ButtonTone.AccentTint)
    }
}

/** "3 TV, 4 scene, 6 preferiti, impostazioni" */
@Composable
fun backupSummary(contents: BackupContents): String {
    val parts = buildList {
        if (contents.tvs.isNotEmpty()) add(pluralStringResource(R.plurals.backup_count_tvs, contents.tvs.size, contents.tvs.size))
        if (contents.macros.isNotEmpty()) add(pluralStringResource(R.plurals.backup_count_scenes, contents.macros.size, contents.macros.size))
        if (contents.favorites.isNotEmpty()) add(pluralStringResource(R.plurals.backup_count_favorites, contents.favorites.size, contents.favorites.size))
        if (contents.settings != null) add(stringResource(R.string.backup_count_settings))
    }
    return parts.joinToString(", ")
}

@Composable
private fun PreviewDialog(contents: BackupContents, mode: RestoreMode, actions: BackupActions) {
    val colors = Remoto.colors
    val scenesOnly = contents.kind == BackupKind.SCENES
    AlertDialog(
        onDismissRequest = actions.onDismissPreview,
        icon = { Icon(Icons.Rounded.SettingsBackupRestore, contentDescription = null, tint = colors.accent) },
        title = { Text(stringResource(if (scenesOnly) R.string.backup_preview_scenes_title else R.string.backup_preview_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(backupSummary(contents), style = MaterialTheme.typography.titleMedium, color = colors.textPrimary)
                if (contents.exportedAt > 0) {
                    Text(
                        stringResource(R.string.backup_preview_date, DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(contents.exportedAt))),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                    )
                }
                if (contents.skipped > 0) {
                    Text(pluralStringResource(R.plurals.backup_skipped, contents.skipped, contents.skipped), style = MaterialTheme.typography.bodySmall, color = colors.warning)
                }
                Column(Modifier.selectableGroup()) {
                    ModeRow(stringResource(R.string.backup_mode_merge), stringResource(R.string.backup_mode_merge_desc), mode == RestoreMode.MERGE) {
                        actions.onMode(RestoreMode.MERGE)
                    }
                    ModeRow(
                        stringResource(R.string.backup_mode_replace),
                        stringResource(if (scenesOnly) R.string.backup_mode_replace_scenes_desc else R.string.backup_mode_replace_desc),
                        mode == RestoreMode.REPLACE,
                    ) { actions.onMode(RestoreMode.REPLACE) }
                }
                if (contents.tvs.isNotEmpty()) {
                    Text(stringResource(R.string.backup_repair_note), style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
                }
            }
        },
        confirmButton = { TextButton(onClick = actions.onConfirmRestore) { Text(stringResource(R.string.backup_restore)) } },
        dismissButton = { TextButton(onClick = actions.onDismissPreview) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@Composable
private fun ModeRow(title: String, description: String, selected: Boolean, onClick: () -> Unit) {
    val colors = Remoto.colors
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        RadioButton(selected = selected, onClick = null, colors = RadioButtonDefaults.colors(selectedColor = colors.accent))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = colors.textPrimary)
            Text(description, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
        }
    }
}

@Preview(name = "Backup", widthDp = 390, heightDp = 1000)
@Composable
private fun BackupPreview() {
    RemotoTheme { BackupScreen(BackupUiState(), BackupActions()) }
}
