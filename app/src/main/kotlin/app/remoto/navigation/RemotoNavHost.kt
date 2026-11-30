package app.remoto.navigation

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import app.remoto.core.haptics.HapticPattern
import app.remoto.feature.brand.BrandChoice
import app.remoto.feature.brand.BrandPickerScreen
import app.remoto.feature.brand.BrandSetupScreen
import app.remoto.feature.brand.ScanScreen
import app.remoto.feature.brand.ScanViewModel
import app.remoto.feature.devices.AddManualScreen
import app.remoto.feature.devices.AddManualViewModel
import app.remoto.feature.devices.DevicesActions
import app.remoto.feature.devices.DevicesEvent
import app.remoto.feature.devices.DevicesScreen
import app.remoto.feature.devices.DevicesViewModel
import app.remoto.feature.pairing.FireTvGuideScreen
import app.remoto.feature.pairing.PairingEvent
import app.remoto.feature.pairing.PairingScreen
import app.remoto.feature.pairing.PairingViewModel
import app.remoto.feature.remote.RemoteEvent
import app.remoto.feature.remote.RemoteScreen
import app.remoto.feature.remote.RemoteViewModel
import app.remoto.feature.settings.SettingsActions
import app.remoto.feature.settings.SettingsEvent
import app.remoto.feature.settings.SettingsScreen
import app.remoto.feature.settings.SettingsViewModel
import app.remoto.ui.components.LocalOptionalHaptics
import app.remoto.ui.theme.LocalReduceMotion
import app.remoto.ui.theme.RemotoEasing
import app.remoto.ui.theme.RemotoMotion
import kotlinx.coroutines.launch

/**
 * App navigation graph. Each destination wires its ViewModel (lifecycle hooks, one-shot events) to a stateless
 * screen. Transitions are shared-axis X: fade + 30dp slide, 300ms emphasized easing (fade only with reduced
 * motion).
 */
@Composable
fun RemotoNavHost(startRoute: AppRoute, navController: NavHostController = rememberNavController()) {
    val reduce = LocalReduceMotion.current
    val shift = with(LocalDensity.current) { 30.dp.roundToPx() }
    val transitions = remember(reduce, shift) { SharedAxis(reduce, shift) }
    NavHost(
        navController = navController,
        startDestination = startRoute,
        enterTransition = { transitions.enter(forward = true) },
        exitTransition = { transitions.exit(forward = true) },
        popEnterTransition = { transitions.enter(forward = false) },
        popExitTransition = { transitions.exit(forward = false) },
    ) {
        composable<Devices> {
            val vm: DevicesViewModel = hiltViewModel()
            LifecycleStartEffect(vm) {
                vm.startScan()
                onStopOrDispose { vm.stopScan() }
            }
            LaunchedEffect(vm) {
                vm.events.collect { event ->
                    when (event) {
                        is DevicesEvent.OpenPairing -> navController.navigate(Pairing(event.deviceId))
                        is DevicesEvent.OpenRemote -> navController.openRemote(event.deviceId)
                    }
                }
            }
            val state by vm.uiState.collectAsStateWithLifecycle()
            DevicesScreen(
                state = state,
                actions = DevicesActions(
                    onSelect = vm::select,
                    onAddDiscovered = vm::saveDiscovered,
                    onAddManual = { navController.navigate(AddManual) },
                    onAddTv = { navController.navigate(BrandPicker) { launchSingleTop = true } },
                    onOpenSettings = { navController.navigate(Settings) { launchSingleTop = true } },
                    onRename = vm::rename,
                    onSetIcon = vm::setIcon,
                    onRepair = vm::repair,
                    onDelete = vm::delete,
                    onRescan = vm::startScan,
                ),
            )
        }
        composable<AddManual> {
            val vm: AddManualViewModel = hiltViewModel()
            LaunchedEffect(vm) {
                vm.events.collect { navController.navigate(Pairing(it.deviceId)) { popUpTo<AddManual> { inclusive = true } } }
            }
            val state by vm.uiState.collectAsStateWithLifecycle()
            AddManualScreen(
                state = state,
                onBack = { navController.back() },
                onInputChange = vm::onInputChange,
                onProbe = vm::probe,
                onSave = vm::save,
            )
        }
        composable<Pairing> {
            val vm: PairingViewModel = hiltViewModel()
            LaunchedEffect(vm) {
                vm.events.collect { event ->
                    when (event) {
                        is PairingEvent.OpenRemote -> navController.openRemote(event.deviceId)
                    }
                }
            }
            val state by vm.uiState.collectAsStateWithLifecycle()
            PairingScreen(
                state = state,
                onBack = { navController.back() },
                onCodeChange = vm::onCodeChange,
                onSubmit = vm::submit,
                onRequestNewCode = vm::requestNewCode,
                onRetry = vm::retry,
            )
        }
        composable<Remote> {
            val vm: RemoteViewModel = hiltViewModel()
            LifecycleStartEffect(vm) {
                vm.onStart()
                onStopOrDispose { vm.onStop() }
            }
            val snackbar = remember { SnackbarHostState() }
            val resources = LocalResources.current
            val scope = rememberCoroutineScope()
            LaunchedEffect(vm) {
                vm.events.collect { event ->
                    when (event) {
                        is RemoteEvent.OpenPairing -> navController.navigate(Pairing(event.deviceId)) { launchSingleTop = true }
                        RemoteEvent.DeviceRemoved -> navController.openDevices()
                        is RemoteEvent.Error -> scope.launch {
                            snackbar.currentSnackbarData?.dismiss()
                            snackbar.showSnackbar(resources.getString(event.error.messageRes))
                        }
                    }
                }
            }
            val state by vm.uiState.collectAsStateWithLifecycle()
            RemoteScreen(
                state = state,
                onKey = { vm.key(it) },
                onSendText = vm::sendText,
                onLaunchApp = vm::launchApp,
                onPower = vm::powerToggle,
                onOpenDevices = { navController.navigate(Devices) { launchSingleTop = true } },
                onRetry = vm::retry,
                onOpenFireTvGuide = { navController.navigate(FireTvGuide) { launchSingleTop = true } },
                snackbarHostState = snackbar,
            )
        }
        composable<Settings> {
            val vm: SettingsViewModel = hiltViewModel()
            LaunchedEffect(vm) {
                vm.events.collect { event ->
                    when (event) {
                        SettingsEvent.AllTvsForgotten -> navController.openDevices()
                    }
                }
            }
            val state by vm.uiState.collectAsStateWithLifecycle()
            val haptics = LocalOptionalHaptics.current
            SettingsScreen(
                state = state,
                actions = SettingsActions(
                    onBack = { navController.back() },
                    onHapticIntensity = vm::setHapticIntensity,
                    onPreviewHaptic = { haptics?.perform(HapticPattern.TAP, intensityOverride = it) },
                    onVolumeKeys = vm::setVolumeKeysControlTv,
                    onLeftHanded = vm::setLeftHandedMode,
                    onOneHanded = vm::setOneHandedMode,
                    onSkin = vm::setThemeSkin,
                    onAccent = vm::setAccentColor,
                    onForgetAll = vm::forgetAllTvs,
                ),
            )
        }
        composable<BrandPicker> {
            BrandPickerScreen(
                onBack = { navController.back() },
                onSelect = { brand -> navController.navigate(BrandSetup(brand.name)) { launchSingleTop = true } },
            )
        }
        composable<BrandSetup> { entry ->
            val brand = BrandChoice.fromKey(entry.toRoute<BrandSetup>().brand)
            val openScan = { navController.navigate(Scan(brand.name)) { launchSingleTop = true } }
            BrandSetupScreen(
                brand = brand,
                onBack = { navController.back() },
                onSearch = openScan,
                onSkip = openScan,
                onAddManual = { navController.navigate(AddManual) },
            )
        }
        composable<Scan> {
            val vm: ScanViewModel = hiltViewModel()
            LifecycleStartEffect(vm) {
                vm.startScan()
                onStopOrDispose { vm.stopScan() }
            }
            LaunchedEffect(vm) {
                vm.events.collect { event ->
                    // The add-a-TV flow is done: back from pairing returns to the device list.
                    navController.navigate(Pairing(event.deviceId)) { popUpTo<BrandPicker> { inclusive = true } }
                }
            }
            val state by vm.uiState.collectAsStateWithLifecycle()
            ScanScreen(
                state = state,
                onBack = { navController.back() },
                onAdd = vm::add,
                onShowAll = vm::showAll,
                onRescan = vm::startScan,
                onAddManual = { navController.navigate(AddManual) },
            )
        }
        composable<FireTvGuide> {
            FireTvGuideScreen(onBack = { navController.back() })
        }
    }
}

/** Shared-axis X transitions; fade-only when the user turned animations off. */
private class SharedAxis(private val reduce: Boolean, private val shift: Int) {
    fun enter(forward: Boolean): EnterTransition =
        if (reduce) {
            fadeIn(tween(0))
        } else {
            fadeIn(tween(RemotoMotion.SCREEN_MS, delayMillis = 60, easing = RemotoEasing.EmphasizedDecelerate)) +
                slideInHorizontally(tween(RemotoMotion.SCREEN_MS, easing = RemotoEasing.Emphasized)) { if (forward) shift else -shift }
        }

    fun exit(forward: Boolean): ExitTransition =
        if (reduce) {
            fadeOut(tween(0))
        } else {
            fadeOut(tween(RemotoMotion.SCREEN_MS / 2, easing = RemotoEasing.EmphasizedAccelerate)) +
                slideOutHorizontally(tween(RemotoMotion.SCREEN_MS, easing = RemotoEasing.Emphasized)) { if (forward) -shift else shift }
        }
}


/** Pops the current screen; with nothing below it, shows the device list instead of closing the app. */
fun NavHostController.back() {
    if (!popBackStack()) openDevices()
}

/** Shows the remote of [deviceId] as the new root of the back stack. */
fun NavHostController.openRemote(deviceId: String) = navigate(Remote(deviceId)) {
    popUpTo(graph.id) { inclusive = true }
    launchSingleTop = true
}

/** Shows the device list as the new root of the back stack. */
fun NavHostController.openDevices() = navigate(Devices) {
    popUpTo(graph.id) { inclusive = true }
    launchSingleTop = true
}
