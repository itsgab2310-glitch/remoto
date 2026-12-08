package app.remoto.feature.remote

import app.remoto.ui.components.sequentialFade
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Dialpad
import androidx.compose.ui.platform.testTag
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import app.remoto.feature.favorites.FavoritesActions
import app.remoto.feature.favorites.FavoritesPanel
import app.remoto.feature.macros.MacroIcon
import app.remoto.feature.macros.MacroRunState
import app.remoto.feature.macros.ProgressRing
import app.remoto.feature.macros.RunStatus
import app.remoto.feature.sleep.SleepTimerChip
import app.remoto.feature.sleep.SleepTimerSheet
import app.remoto.feature.voice.VoiceFeedback
import app.remoto.feature.voice.VoiceOverlay
import app.remoto.feature.voice.rememberVoiceSession
import app.remoto.ui.components.GlassIconButton
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.FastRewind
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import app.remoto.R
import app.remoto.core.haptics.HapticPattern
import app.remoto.core.input.contentDescriptionRes
import app.remoto.core.model.ConnectionState
import app.remoto.core.model.KnownApp
import app.remoto.core.model.RemoteKey
import app.remoto.core.model.TvBrand
import app.remoto.core.model.TvCapability
import app.remoto.core.model.TvDevice
import app.remoto.core.model.TvProtocol
import app.remoto.core.model.VolumeState
import app.remoto.core.ui.UiError
import app.remoto.feature.devices.brandModelLine
import app.remoto.ui.components.ButtonTone
import app.remoto.ui.components.DPad
import app.remoto.ui.components.EntranceItem
import app.remoto.ui.components.GlassButton
import app.remoto.ui.components.PillLabel
import app.remoto.ui.components.RemoteKeyButton
import app.remoto.ui.components.Rocker
import app.remoto.ui.components.SegmentedBar
import app.remoto.ui.components.StatusChip
import app.remoto.ui.theme.Remoto
import app.remoto.ui.theme.RemotoShapes
import app.remoto.ui.theme.RemotoTheme
import app.remoto.ui.theme.glass
import app.remoto.ui.theme.remotoBackground
import kotlinx.coroutines.delay

/** Tabs of the bottom segmented bar. */
enum class RemoteTab(val labelRes: Int, val icon: ImageVector) {
    KEYS(R.string.remote_tab_keys, Icons.Rounded.Apps),
    TOUCHPAD(R.string.remote_tab_touchpad, Icons.Rounded.TouchApp),
    KEYBOARD(R.string.remote_tab_keyboard, Icons.Rounded.Keyboard),
    FAVORITES(R.string.remote_tab_favorites, Icons.Rounded.Star),
}

/**
 * Phase 6 callbacks of the remote: scenes, favorites, sleep timer and voice. Defaults are no-ops so previews and tests
 * can omit them.
 */
data class RemoteExtras(
    val onRunMacro: (String) -> Unit = {},
    val onStopMacro: () -> Unit = {},
    val onOpenScenes: () -> Unit = {},
    val onCreateScene: () -> Unit = {},
    val favorites: FavoritesActions = FavoritesActions(),
    val onStartSleepTimer: (minutes: Int, fade: Boolean) -> Unit = { _, _ -> },
    val onCancelSleepTimer: () -> Unit = {},
    /** Acts on a recognized phrase; returns what happened (shown in the voice sheet). */
    val onVoiceResult: (String) -> VoiceFeedback? = { null },
    /** The "Comando vocale" launcher shortcut asked to start listening as soon as the remote shows. */
    val voiceRequested: Boolean = false,
    /** Called once the requested voice session has been started. */
    val onVoiceRequestHandled: () -> Unit = {},
    /** Touchpad pointer mode callbacks (its `ui` is filled from the state by the screen). */
    val pointer: TouchpadPointer = TouchpadPointer(),
)

/**
 * Capabilities used to lay out the remote. Until the TV reports its own (no controller yet, e.g. offline), the
 * basic keys are assumed so the remote never shows up empty; text input and app shortcuts wait for the TV.
 */
internal fun RemoteUiState.layoutCapabilities(): Set<TvCapability> = capabilities.ifEmpty { setOf(TvCapability.KEYS) }

/**
 * Remote control screen (stateless). [onKey] sends a key press (also for each repeat of a held key).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RemoteScreen(
    state: RemoteUiState,
    onKey: (RemoteKey) -> Unit,
    onSendText: (String) -> Unit,
    onLaunchApp: (KnownApp) -> Unit,
    onPower: () -> Unit,
    onOpenDevices: () -> Unit,
    onRetry: () -> Unit,
    onOpenFireTvGuide: () -> Unit,
    modifier: Modifier = Modifier,
    snackbarHostState: SnackbarHostState = remember { SnackbarHostState() },
    initialTab: RemoteTab = RemoteTab.KEYS,
    extras: RemoteExtras = RemoteExtras(),
) {
    val caps = state.layoutCapabilities()
    val tabs = buildList {
        add(RemoteTab.KEYS)
        if (TvCapability.KEYS in caps) add(RemoteTab.TOUCHPAD)
        if (TvCapability.TEXT_INPUT in caps) add(RemoteTab.KEYBOARD)
        add(RemoteTab.FAVORITES)
    }
    var sleepSheet by rememberSaveable { mutableStateOf(false) }
    var keypadSheet by rememberSaveable { mutableStateOf(false) }
    val openKeypad: (() -> Unit)? = if (state.hasDigitKeys && TvCapability.KEYS in caps) ({ keypadSheet = true }) else null
    val voice = rememberVoiceSession(extras.onVoiceResult)
    LaunchedEffect(extras.voiceRequested) {
        if (extras.voiceRequested) {
            extras.onVoiceRequestHandled()
            voice.start()
        }
    }
    var tab by rememberSaveable { mutableStateOf(initialTab) }
    if (tab !in tabs) tab = RemoteTab.KEYS
    // The staggered entrance plays once, when the screen first appears; later tab switches just crossfade.
    var playEntrance by remember { mutableStateOf(true) }
    LaunchedEffect(Unit) {
        delay(1_200)
        playEntrance = false
    }
    val onKeyPress: (RemoteKey, Boolean) -> Unit = { key, _ -> onKey(key) }
    val reduce = Remoto.reduceMotion

    Box(modifier.fillMaxSize().remotoBackground(Remoto.colors)) {
        BoxWithConstraints(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
            val oneHandedTop = if (state.oneHandedMode) maxHeight * 0.3f else 0.dp
            val dpadSize = min(236.dp, maxWidth * 0.66f)
            val touchpadHeight = maxOf(320.dp, maxHeight * 0.5f)
            Column(Modifier.fillMaxSize().padding(top = oneHandedTop)) {
                Column(
                    Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 20.dp),
                    verticalArrangement = Arrangement.spacedBy(18.dp),
                ) {
                    Spacer(Modifier.height(4.dp))
                    EntranceItem(0, play = playEntrance) {
                        RemoteHeader(state, onPower, onOpenDevices)
                    }
                    EntranceItem(1, play = playEntrance) {
                        QuickActionsRow(
                            state = state,
                            onVoice = voice::start,
                            onSleep = { sleepSheet = true },
                            onCancelSleep = extras.onCancelSleepTimer,
                            onScenes = extras.onOpenScenes,
                            onKeypad = openKeypad,
                        )
                    }
                    AnimatedVisibility(
                        visible = state.error != null && state.connectionUi != ConnectionUi.CONNECTING,
                        enter = fadeIn() + expandVertically(),
                        exit = fadeOut() + shrinkVertically(),
                    ) {
                        state.error?.let { ErrorBanner(it, onRetry, onOpenFireTvGuide) }
                    }
                    AnimatedContent(
                        targetState = tab,
                        transitionSpec = { sequentialFade(reduce) },
                        contentAlignment = Alignment.TopCenter,
                        label = "tab",
                    ) { current ->
                        when (current) {
                            RemoteTab.KEYS -> KeysTab(state, caps, dpadSize, onKeyPress, onLaunchApp, playEntrance, extras)
                            RemoteTab.TOUCHPAD -> TouchpadPanel(
                                onKey,
                                Modifier.height(touchpadHeight),
                                pointer = extras.pointer.copy(ui = state.touchpadModeUi),
                            )
                            RemoteTab.KEYBOARD -> KeyboardPanel(onSendText, onKey)
                            RemoteTab.FAVORITES -> Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                if (openKeypad != null) {
                                    Box(Modifier.fillMaxWidth(), contentAlignment = if (state.leftHandedMode) Alignment.CenterStart else Alignment.CenterEnd) {
                                        KeypadButton(openKeypad)
                                    }
                                }
                                FavoritesPanel(state.favorites, extras.favorites)
                            }
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                }
                if (tabs.size > 1) {
                    EntranceItem(8, play = playEntrance, modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp)) {
                        SegmentedBar(
                            options = tabs,
                            selected = tab,
                            onSelect = { tab = it },
                            label = { stringResource(it.labelRes) },
                            icon = { it.icon },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }
        SnackbarHost(snackbarHostState, Modifier.align(Alignment.BottomCenter).windowInsetsPadding(WindowInsets.safeDrawing).padding(bottom = 84.dp))
        VoiceOverlay(voice)
    }
    if (keypadSheet) {
        ModalBottomSheet(
            onDismissRequest = { keypadSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        ) {
            NumericKeypad(
                onKey = onKey,
                onDone = { keypadSheet = false },
                leftHanded = state.leftHandedMode,
                modifier = Modifier.padding(bottom = 24.dp),
            )
        }
    }
    if (sleepSheet) {
        ModalBottomSheet(
            onDismissRequest = { sleepSheet = false },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        ) {
            SleepTimerSheet(
                deviceName = state.device?.name ?: stringResource(R.string.remote_your_tv),
                timer = state.sleepTimer,
                fadePreference = state.sleepFadePreference,
                onStart = { minutes, fade ->
                    extras.onStartSleepTimer(minutes, fade)
                    sleepSheet = false
                },
                onCancel = {
                    extras.onCancelSleepTimer()
                    sleepSheet = false
                },
            )
        }
    }
}

/**
 * Mic, sleep timer and scenes shortcuts under the header. Mirrored in left-handed mode so the mic stays under the
 * thumb on the power-button side.
 */
@Composable
private fun QuickActionsRow(
    state: RemoteUiState,
    onVoice: () -> Unit,
    onSleep: () -> Unit,
    onCancelSleep: () -> Unit,
    onScenes: () -> Unit,
    onKeypad: (() -> Unit)?,
) {
    val colors = Remoto.colors
    val mic: @Composable () -> Unit = {
        GlassIconButton(
            Icons.Rounded.Mic,
            stringResource(R.string.voice_mic),
            onClick = onVoice,
            tone = ButtonTone.AccentTint,
            size = 48.dp,
        )
    }
    val scenes: @Composable () -> Unit = {
        GlassButton(onClick = onScenes, modifier = Modifier.heightIn(min = 48.dp), shape = RemotoShapes.Pill) {
            PillLabel(stringResource(R.string.remote_scenes), Icons.Rounded.AutoAwesome, colors.textPrimary)
        }
    }
    val timer: @Composable () -> Unit = { SleepTimerChip(state.sleepTimer, onSleep, onCancelSleep) }
    val keypad: @Composable () -> Unit = { if (onKeypad != null) KeypadButton(onKeypad) }
    val items = if (state.leftHandedMode) listOf(mic, keypad, timer, scenes) else listOf(scenes, timer, keypad, mic)
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(10.dp, if (state.leftHandedMode) Alignment.Start else Alignment.End),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        items.forEach { it() }
    }
}

/** "123" pill that opens the numeric keypad sheet. */
@Composable
private fun KeypadButton(onClick: () -> Unit) {
    GlassButton(
        onClick = onClick,
        modifier = Modifier.heightIn(min = 48.dp).testTag("keypad_open"),
        shape = RemotoShapes.Pill,
        contentDescription = stringResource(R.string.keypad_open),
    ) {
        PillLabel(stringResource(R.string.keypad_short), Icons.Rounded.Dialpad, Remoto.colors.textPrimary)
    }
}

/** Saved scenes as chips (tap = run, tap again while running = stop), plus "all scenes" / "create". */
@Composable
private fun ScenesRow(state: RemoteUiState, extras: RemoteExtras) {
    val colors = Remoto.colors
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            stringResource(R.string.remote_scenes),
            style = MaterialTheme.typography.labelMedium,
            color = colors.textSecondary,
            modifier = Modifier.padding(start = 4.dp).semantics { heading() },
        )
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            state.macros.forEach { macro ->
                val run = state.macroRun.takeIf { it.activeMacroId == macro.id }
                val running = run as? MacroRunState.Running
                val label = if (running != null) stringResource(R.string.macros_stop, macro.name) else stringResource(R.string.macros_run, macro.name)
                GlassButton(
                    onClick = { if (running != null) extras.onStopMacro() else extras.onRunMacro(macro.id) },
                    modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = label },
                    shape = RemotoShapes.Pill,
                    tone = if (run != null) ButtonTone.AccentTint else ButtonTone.Glass,
                ) {
                    Row(
                        Modifier.padding(start = 12.dp, end = 18.dp, top = 6.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (running != null) {
                            ProgressRing(running.progress, 28.dp) { Icon(Icons.Rounded.Stop, contentDescription = null, modifier = Modifier.size(14.dp)) }
                        } else {
                            Icon(MacroIcon.fromKey(macro.iconKey).vector, contentDescription = null, tint = colors.accent, modifier = Modifier.size(20.dp))
                        }
                        Text(macro.name, style = MaterialTheme.typography.labelLarge, color = colors.textPrimary, maxLines = 1)
                    }
                }
            }
            val (text, action) = if (state.macros.isEmpty()) {
                stringResource(R.string.remote_scenes_create) to extras.onCreateScene
            } else {
                stringResource(R.string.remote_scenes_all) to extras.onOpenScenes
            }
            GlassButton(onClick = action, modifier = Modifier.heightIn(min = 48.dp), shape = RemotoShapes.Pill, tone = ButtonTone.Ghost) {
                PillLabel(text, if (state.macros.isEmpty()) Icons.Rounded.Add else null, colors.textSecondary)
            }
        }
        RunStatus(state.macroRun.takeIf { it !is MacroRunState.Idle }, Modifier.padding(start = 4.dp))
    }
}

@Composable
private fun RemoteHeader(state: RemoteUiState, onPower: () -> Unit, onOpenDevices: () -> Unit) {
    val colors = Remoto.colors
    val device = state.device
    val name = device?.name ?: stringResource(R.string.remote_your_tv)
    val line = device?.let { brandModelLine(it.brand, it.model) }
    val switchLabel = stringResource(R.string.remote_open_devices)
    val power: @Composable () -> Unit = {
        GlassButton(
            onClick = onPower,
            modifier = Modifier.size(56.dp),
            shape = RemotoShapes.Pill,
            tone = ButtonTone.Danger,
            haptic = HapticPattern.HEAVY,
            contentDescription = stringResource(RemoteKey.POWER.contentDescriptionRes),
        ) { Icon(Icons.Rounded.PowerSettingsNew, contentDescription = null, modifier = Modifier.size(26.dp)) }
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        if (state.leftHandedMode) power()
        Column(Modifier.weight(1f)) {
            Row(
                Modifier
                    .clip(RemotoShapes.Small)
                    .clickable(role = Role.Button, onClickLabel = switchLabel, onClick = onOpenDevices)
                    .heightIn(min = 48.dp)
                    .semantics { heading() },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    name,
                    style = MaterialTheme.typography.headlineSmall,
                    color = colors.textPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                Icon(Icons.Rounded.ExpandMore, contentDescription = switchLabel, tint = colors.textSecondary, modifier = Modifier.padding(start = 4.dp).size(26.dp))
            }
            StatusChip(state.connectionUi, line)
        }
        if (!state.leftHandedMode) power()
    }
}

@Composable
private fun ErrorBanner(error: UiError, onRetry: () -> Unit, onOpenFireTvGuide: () -> Unit) {
    val colors = Remoto.colors
    Row(
        Modifier
            .fillMaxWidth()
            .glass(RemotoShapes.Button, colors, fill = colors.warning.copy(alpha = 0.10f), border = colors.warning.copy(alpha = 0.35f))
            .padding(start = 16.dp, end = 8.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(Icons.Rounded.WarningAmber, contentDescription = null, tint = colors.warning)
        Text(stringResource(error.messageRes), style = MaterialTheme.typography.bodyMedium, color = colors.textPrimary, modifier = Modifier.weight(1f))
        if (error.showsFireTvGuide) {
            TextButton(onClick = onOpenFireTvGuide) { Text(stringResource(R.string.action_show_guide), color = colors.warning) }
        } else {
            TextButton(onClick = onRetry) { Text(stringResource(R.string.action_retry), color = colors.warning) }
        }
    }
}

@Composable
private fun KeysTab(
    state: RemoteUiState,
    caps: Set<TvCapability>,
    dpadSize: androidx.compose.ui.unit.Dp,
    onKey: (RemoteKey, Boolean) -> Unit,
    onLaunchApp: (KnownApp) -> Unit,
    playEntrance: Boolean,
    extras: RemoteExtras,
) {
    val hasKeys = TvCapability.KEYS in caps
    Column(verticalArrangement = Arrangement.spacedBy(18.dp)) {
        if (hasKeys) {
            EntranceItem(2, play = playEntrance, overshoot = true, modifier = Modifier.fillMaxWidth()) {
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { DPad(onKey, size = dpadSize) }
            }
            EntranceItem(3, play = playEntrance) { NavRow(onKey) }
            EntranceItem(4, play = playEntrance) { RockerRow(state, onKey) }
            EntranceItem(5, play = playEntrance) { MediaRow(onKey) }
        }
        if (TvCapability.APP_LAUNCH in caps) {
            EntranceItem(6, play = playEntrance) { AppsRow(onLaunchApp) }
        }
        EntranceItem(7, play = playEntrance) { ScenesRow(state, extras) }
    }
}

@Composable
private fun NavRow(onKey: (RemoteKey, Boolean) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        listOf(
            RemoteKey.BACK to Icons.AutoMirrored.Rounded.ArrowBack,
            RemoteKey.HOME to Icons.Rounded.Home,
            RemoteKey.MENU to Icons.Rounded.Menu,
        ).forEach { (key, icon) ->
            RemoteKeyButton(
                key = key,
                onKey = onKey,
                modifier = Modifier.weight(1f).heightIn(min = 56.dp),
                shape = RemotoShapes.Pill,
                contentDescription = null,
            ) { PillLabel(stringResource(key.contentDescriptionRes), icon) }
        }
    }
}

@Composable
private fun RockerRow(state: RemoteUiState, onKey: (RemoteKey, Boolean) -> Unit) {
    val volume = state.volume
    val volumeLabel = if (volume != null) stringResource(R.string.remote_volume_level, volume.level) else stringResource(R.string.remote_volume)
    val volumeRocker: @Composable (Modifier) -> Unit = { m ->
        Rocker(RemoteKey.VOLUME_UP, RemoteKey.VOLUME_DOWN, volumeLabel, onKey, m)
    }
    val channelRocker: @Composable (Modifier) -> Unit = { m ->
        Rocker(
            RemoteKey.CHANNEL_UP,
            RemoteKey.CHANNEL_DOWN,
            stringResource(R.string.remote_channel),
            onKey,
            m,
            upIcon = Icons.Rounded.KeyboardArrowUp,
            downIcon = Icons.Rounded.KeyboardArrowDown,
        )
    }
    val muted = volume?.muted == true
    val mutedLabel = stringResource(R.string.remote_muted)
    if (!state.hasVolumeKeys) {
        // e.g. Sky Q: volume belongs to the TV's own remote, so only the channel rocker is shown.
        channelRocker(Modifier.fillMaxWidth().heightIn(min = 128.dp))
        return
    }
    Row(Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        val first = if (state.leftHandedMode) channelRocker else volumeRocker
        val last = if (state.leftHandedMode) volumeRocker else channelRocker
        first(Modifier.weight(1f).fillMaxHeight())
        RemoteKeyButton(
            key = RemoteKey.MUTE,
            onKey = onKey,
            modifier = Modifier
                .width(72.dp)
                .fillMaxHeight()
                .heightIn(min = 128.dp)
                .semantics { if (muted) stateDescription = mutedLabel },
            shape = RemotoShapes.Card,
            tone = if (muted) ButtonTone.AccentTint else ButtonTone.Glass,
        ) {
            Icon(if (muted) Icons.AutoMirrored.Rounded.VolumeOff else Icons.AutoMirrored.Rounded.VolumeUp, contentDescription = null, modifier = Modifier.size(26.dp))
        }
        last(Modifier.weight(1f).fillMaxHeight())
    }
}

@Composable
private fun MediaRow(onKey: (RemoteKey, Boolean) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        RemoteKeyButton(RemoteKey.REWIND, onKey, Modifier.weight(1f).heightIn(min = 56.dp), shape = RemotoShapes.ButtonLarge) {
            Icon(Icons.Rounded.FastRewind, contentDescription = null)
        }
        RemoteKeyButton(RemoteKey.PLAY_PAUSE, onKey, Modifier.weight(1f).heightIn(min = 56.dp), shape = RemotoShapes.ButtonLarge, tone = ButtonTone.AccentTint) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.PlayArrow, contentDescription = null)
                Icon(Icons.Rounded.Pause, contentDescription = null, modifier = Modifier.size(20.dp))
            }
        }
        RemoteKeyButton(RemoteKey.FAST_FORWARD, onKey, Modifier.weight(1f).heightIn(min = 56.dp), shape = RemotoShapes.ButtonLarge) {
            Icon(Icons.Rounded.FastForward, contentDescription = null)
        }
    }
}

/** Quick-launch apps, as text pills (no brand logos). */
internal val QuickApps = listOf(KnownApp.NETFLIX, KnownApp.YOUTUBE, KnownApp.PRIME_VIDEO, KnownApp.RAIPLAY, KnownApp.DISNEY_PLUS, KnownApp.SPOTIFY)

@Composable
private fun AppsRow(onLaunchApp: (KnownApp) -> Unit) {
    val colors = Remoto.colors
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            stringResource(R.string.remote_apps),
            style = MaterialTheme.typography.labelMedium,
            color = colors.textSecondary,
            modifier = Modifier.padding(start = 4.dp).semantics { heading() },
        )
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            QuickApps.forEach { app ->
                val label = stringResource(R.string.app_launch_content_description, app.displayName)
                GlassButton(
                    onClick = { onLaunchApp(app) },
                    modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = label },
                    shape = RemotoShapes.Pill,
                ) {
                    Text(
                        app.displayName,
                        style = MaterialTheme.typography.labelLarge,
                        color = colors.textPrimary,
                        modifier = Modifier.padding(horizontal = 18.dp, vertical = 12.dp),
                    )
                }
            }
        }
    }
}

private val previewDevice = TvDevice(
    id = "tv-1",
    name = "Soggiorno",
    host = "192.168.1.40",
    protocol = TvProtocol.SONY_BRAVIA,
    brand = TvBrand.SONY,
    model = "Bravia",
)

internal val previewRemoteState = RemoteUiState(
    device = previewDevice,
    connection = ConnectionState.Connected,
    connectionUi = ConnectionUi.CONNECTED,
    capabilities = setOf(TvCapability.KEYS, TvCapability.TEXT_INPUT, TvCapability.APP_LAUNCH, TvCapability.VOLUME_STATE),
    volume = VolumeState(level = 18, max = 100, muted = false),
)

@Preview(name = "Remote", widthDp = 390, heightDp = 844)
@Composable
private fun RemoteScreenPreview() {
    RemotoTheme {
        RemoteScreen(previewRemoteState, {}, {}, {}, {}, {}, {}, {})
    }
}

@Preview(name = "Remote · left-handed, offline", widthDp = 390, heightDp = 844)
@Composable
private fun RemoteScreenOfflinePreview() {
    RemotoTheme {
        RemoteScreen(
            previewRemoteState.copy(
                connection = ConnectionState.Disconnected,
                connectionUi = ConnectionUi.OFFLINE,
                capabilities = emptySet(),
                volume = null,
                isOnLocalNetwork = false,
                leftHandedMode = true,
            ),
            {}, {}, {}, {}, {}, {}, {},
        )
    }
}
