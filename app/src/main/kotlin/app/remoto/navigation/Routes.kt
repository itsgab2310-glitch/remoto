package app.remoto.navigation

import app.remoto.core.model.TvDevice
import kotlinx.serialization.Serializable

/** Type-safe Navigation Compose destinations. */
@Serializable
sealed interface AppRoute

/** Saved TVs plus live discovery. */
@Serializable
data object Devices : AppRoute

/** Add a TV by typing its IP address. */
@Serializable
data object AddManual : AppRoute

/** Pair the saved TV [deviceId]. */
@Serializable
data class Pairing(val deviceId: String) : AppRoute

/**
 * The remote control for the saved TV [deviceId]. [autoSwitched] is `true` when the home-TV auto-detect opened it
 * (the screen then says "Collegato a …" once).
 */
@Serializable
data class Remote(val deviceId: String, val autoSwitched: Boolean = false) : AppRoute

/** First-launch introduction (3 pages), before the brand picker. */
@Serializable
data object Onboarding : AppRoute

/** Saved scenes (macros). */
@Serializable
data object Macros : AppRoute

/** Scene editor: edits [macroId], or creates a new scene when `null`. */
@Serializable
data class MacroEditor(val macroId: String? = null) : AppRoute

/** Backup, restore and scene export. */
@Serializable
data object Backup : AppRoute

@Serializable
data object Settings : AppRoute

/** How to turn on ADB debugging on a Fire TV (reached from the "ADB disabled" error). */
@Serializable
data object FireTvGuide : AppRoute

/** "Che TV hai?": pick the brand before scanning. */
@Serializable
data object BrandPicker : AppRoute

/** One-time setup checklist of [brand] (a `BrandChoice` name). */
@Serializable
data class BrandSetup(val brand: String) : AppRoute

/** Network scan focused on [brand] (a `BrandChoice` name), with "show all" for the rest. */
@Serializable
data class Scan(val brand: String) : AppRoute

/** Name of the `brand` argument of [BrandSetup] and [Scan] inside a destination's `SavedStateHandle`. */
internal const val ARG_BRAND = "brand"

/**
 * Name of the `deviceId` argument of [Pairing] and [Remote] inside a destination's `SavedStateHandle`
 * (type-safe navigation stores each property under its own name).
 */
internal const val ARG_DEVICE_ID = "deviceId"

/**
 * Where the app opens: the remote of the selected TV if it is still saved, else of the most recently used
 * TV, else (nothing saved) the onboarding on first launch or the "Che TV hai?" brand picker afterwards.
 */
fun startDestination(selectedDeviceId: String?, saved: List<TvDevice>, onboardingDone: Boolean = true): AppRoute {
    val target = saved.firstOrNull { it.id == selectedDeviceId } ?: saved.firstOrNull()
    return target?.let { Remote(it.id) } ?: if (onboardingDone) BrandPicker else Onboarding
}
