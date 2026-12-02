package app.remoto.feature.favorites

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.LiveTv
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.remoto.R
import app.remoto.core.haptics.HapticPattern
import app.remoto.core.model.Favorite
import app.remoto.core.model.KnownApp
import app.remoto.ui.components.ButtonTone
import app.remoto.ui.components.DashedButton
import app.remoto.ui.components.GlassButton
import app.remoto.ui.components.GlassIconButton
import app.remoto.ui.components.GlassTextField
import app.remoto.ui.components.PrimaryButton
import app.remoto.ui.components.SegmentedBar
import app.remoto.ui.components.animatedPressScale
import app.remoto.ui.components.pressTracking
import app.remoto.ui.components.rememberHapticPlayer
import app.remoto.ui.components.rememberPressState
import app.remoto.ui.theme.Remoto
import app.remoto.ui.theme.RemotoShapes
import app.remoto.ui.theme.SpaceGroteskFamily
import app.remoto.ui.theme.glass
import java.util.UUID

/** Callbacks of the favorites grid. */
data class FavoritesActions(
    val onOpen: (Favorite) -> Unit = {},
    val onAdd: (Favorite) -> Unit = {},
    val onRemove: (String) -> Unit = {},
    val onMove: (String, Int) -> Unit = { _, _ -> },
)

/** Columns of the grid (fewer with large fonts so labels keep fitting). */
private fun columnsFor(fontScale: Float): Int = if (fontScale >= 1.5f) 2 else 3

/**
 * Favorites grid: apps and channels, one tap away. Long press (or the pencil) enters edit mode, where tiles wiggle
 * gently and show move / remove controls; "Fatto" leaves it. TalkBack gets move / remove as custom actions on each
 * tile at any time.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FavoritesPanel(
    favorites: List<Favorite>,
    actions: FavoritesActions,
    modifier: Modifier = Modifier,
    initialEditing: Boolean = false,
) {
    val colors = Remoto.colors
    var editing by rememberSaveable { mutableStateOf(initialEditing) }
    var adding by rememberSaveable { mutableStateOf(false) }
    if (favorites.isEmpty()) editing = false
    val columns = columnsFor(androidx.compose.ui.platform.LocalDensity.current.fontScale)
    Column(modifier.fillMaxWidth().testTag("favorites"), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (editing) stringResource(R.string.favorites_editing) else stringResource(R.string.favorites_empty_title),
                style = MaterialTheme.typography.labelMedium,
                color = if (editing) colors.accent else colors.textSecondary,
                modifier = Modifier
                    .weight(1f)
                    .padding(start = 4.dp)
                    .semantics {
                        heading()
                        liveRegion = LiveRegionMode.Polite
                    },
            )
            if (favorites.isNotEmpty()) {
                if (editing) {
                    GlassButton(
                        onClick = { editing = false },
                        modifier = Modifier.heightIn(min = 48.dp),
                        shape = RemotoShapes.Pill,
                        tone = ButtonTone.AccentTint,
                    ) {
                        Text(
                            stringResource(R.string.action_done),
                            style = MaterialTheme.typography.labelLarge,
                            modifier = Modifier.padding(horizontal = 18.dp, vertical = 12.dp),
                        )
                    }
                } else {
                    GlassIconButton(Icons.Rounded.Edit, stringResource(R.string.favorites_edit), onClick = { editing = true }, tone = ButtonTone.Ghost)
                }
            }
        }
        if (favorites.isEmpty()) {
            Text(stringResource(R.string.favorites_empty_body), style = MaterialTheme.typography.bodyMedium, color = colors.textSecondary)
        }
        favorites.chunked(columns).forEachIndexed { rowIndex, row ->
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                row.forEachIndexed { col, favorite ->
                    val index = rowIndex * columns + col
                    FavoriteTile(
                        favorite = favorite,
                        editing = editing,
                        isFirst = index == 0,
                        isLast = index == favorites.lastIndex,
                        onOpen = { actions.onOpen(favorite) },
                        onLongPress = { editing = true },
                        onMove = { actions.onMove(favorite.id, it) },
                        onRemove = { actions.onRemove(favorite.id) },
                        modifier = Modifier.weight(1f),
                    )
                }
                repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
        if (favorites.size < Favorite.MAX_FAVORITES) {
            DashedButton(stringResource(R.string.favorites_add), Icons.Rounded.Add, { adding = true }, Modifier.fillMaxWidth())
        }
    }
    if (adding) {
        ModalBottomSheet(
            onDismissRequest = { adding = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        ) {
            AddFavoriteSheet(
                existingApps = favorites.filterIsInstance<Favorite.App>().map { it.app }.toSet(),
                onAdd = {
                    actions.onAdd(it)
                    adding = false
                },
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FavoriteTile(
    favorite: Favorite,
    editing: Boolean,
    isFirst: Boolean,
    isLast: Boolean,
    onOpen: () -> Unit,
    onLongPress: () -> Unit,
    onMove: (Int) -> Unit,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = Remoto.colors
    val haptics = rememberHapticPlayer()
    val press = rememberPressState()
    val scale by animatedPressScale(press)
    val reduce = Remoto.reduceMotion
    val wiggle = if (editing && !reduce) {
        rememberInfiniteTransition(label = "wiggle").animateFloat(
            -1.2f,
            1.2f,
            infiniteRepeatable(tween(140), RepeatMode.Reverse),
            label = "angle",
        ).value
    } else {
        0f
    }
    val (title, subtitle, description) = when (favorite) {
        is Favorite.App -> Triple(favorite.app.displayName, null, stringResource(R.string.app_launch_content_description, favorite.app.displayName))
        is Favorite.Channel -> Triple(favorite.number, favorite.name, stringResource(R.string.favorites_channel_cd, favorite.number, favorite.name))
    }
    val beforeLabel = stringResource(R.string.favorites_move_before)
    val afterLabel = stringResource(R.string.favorites_move_after)
    val removeLabel = stringResource(R.string.favorites_remove, subtitle ?: title)
    val editLabel = stringResource(R.string.favorites_edit)
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Box(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 84.dp)
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                    rotationZ = wiggle
                }
                .glass(
                    RemotoShapes.ButtonLarge,
                    colors,
                    fill = if (editing) colors.glassStrong else colors.glass,
                    border = if (editing) colors.accent.copy(alpha = 0.5f) else colors.glassBorder,
                )
                .pressTracking(press)
                .combinedClickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    role = Role.Button,
                    onLongClickLabel = editLabel,
                    onLongClick = {
                        haptics.play(HapticPattern.HEAVY)
                        onLongPress()
                    },
                    onClick = {
                        if (!editing) {
                            haptics.play(HapticPattern.TAP)
                            onOpen()
                        }
                    },
                )
                .semantics(mergeDescendants = true) {
                    contentDescription = description
                    customActions = buildList {
                        if (!isFirst) add(CustomAccessibilityAction(beforeLabel) { onMove(-1); true })
                        if (!isLast) add(CustomAccessibilityAction(afterLabel) { onMove(1); true })
                        add(CustomAccessibilityAction(removeLabel) { onRemove(); true })
                    }
                }
                .padding(horizontal = 8.dp, vertical = 10.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    title,
                    fontFamily = SpaceGroteskFamily,
                    fontSize = if (favorite is Favorite.Channel) 26.sp else 15.sp,
                    style = MaterialTheme.typography.titleMedium,
                    color = if (favorite is Favorite.Channel) colors.accent else colors.textPrimary,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (subtitle != null) {
                    Text(subtitle, style = MaterialTheme.typography.labelMedium, color = colors.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        if (editing) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                GlassIconButton(Icons.AutoMirrored.Rounded.KeyboardArrowLeft, beforeLabel, { if (!isFirst) onMove(-1) }, tone = ButtonTone.Ghost, size = 48.dp)
                GlassIconButton(Icons.Rounded.Close, removeLabel, onRemove, tone = ButtonTone.Danger, size = 48.dp)
                GlassIconButton(Icons.AutoMirrored.Rounded.KeyboardArrowRight, afterLabel, { if (!isLast) onMove(1) }, tone = ButtonTone.Ghost, size = 48.dp)
            }
        }
    }
}

private enum class FavoriteKind { APP, CHANNEL }

@Composable
private fun AddFavoriteSheet(existingApps: Set<KnownApp>, onAdd: (Favorite) -> Unit) {
    val colors = Remoto.colors
    var kind by rememberSaveable { mutableStateOf(FavoriteKind.APP) }
    Column(
        Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
            .padding(bottom = 16.dp)
            .navigationBarsPadding(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            stringResource(R.string.favorites_sheet_title),
            style = MaterialTheme.typography.titleLarge,
            color = colors.textPrimary,
            modifier = Modifier.semantics { heading() },
        )
        SegmentedBar(
            options = FavoriteKind.entries,
            selected = kind,
            onSelect = { kind = it },
            label = { stringResource(if (it == FavoriteKind.APP) R.string.favorites_kind_app else R.string.favorites_kind_channel) },
            icon = { if (it == FavoriteKind.APP) Icons.Rounded.Apps else Icons.Rounded.LiveTv },
            modifier = Modifier.fillMaxWidth(),
        )
        when (kind) {
            FavoriteKind.APP -> {
                val available = KnownApp.entries.filterNot { it in existingApps }
                if (available.isEmpty()) {
                    Text(stringResource(R.string.favorites_all_apps_added), style = MaterialTheme.typography.bodyMedium, color = colors.textSecondary)
                }
                available.forEach { app ->
                    GlassButton(
                        onClick = { onAdd(Favorite.App(UUID.randomUUID().toString(), app)) },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
                        shape = RemotoShapes.ButtonLarge,
                    ) {
                        Text(
                            app.displayName,
                            style = MaterialTheme.typography.titleSmall,
                            color = colors.textPrimary,
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp),
                        )
                    }
                }
            }
            FavoriteKind.CHANNEL -> ChannelForm(onAdd)
        }
    }
}

@Composable
private fun ChannelForm(onAdd: (Favorite) -> Unit) {
    val colors = Remoto.colors
    var name by rememberSaveable { mutableStateOf("") }
    var number by rememberSaveable { mutableStateOf("") }
    var sendOk by rememberSaveable { mutableStateOf(true) }
    GlassTextField(name, { name = it.take(24) }, stringResource(R.string.favorites_channel_name))
    GlassTextField(
        number,
        { number = it.filter(Char::isDigit).take(4) },
        stringResource(R.string.favorites_channel_number),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
    )
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .toggleable(value = sendOk, role = Role.Switch, onValueChange = { sendOk = it }),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.favorites_channel_ok), style = MaterialTheme.typography.titleSmall, color = colors.textPrimary)
            Text(stringResource(R.string.favorites_channel_ok_desc), style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
        }
        Switch(
            checked = sendOk,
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
        stringResource(R.string.action_add),
        {
            onAdd(Favorite.Channel(UUID.randomUUID().toString(), name.trim().ifEmpty { number }, number, sendOk))
        },
        Modifier.fillMaxWidth(),
        enabled = number.isNotEmpty(),
    )
}

