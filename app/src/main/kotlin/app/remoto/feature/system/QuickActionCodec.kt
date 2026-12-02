package app.remoto.feature.system

import app.remoto.core.model.Macro
import app.remoto.core.model.RemoteKey

/**
 * String form of the [QuickAction]s that travel in intents, widget action parameters and shortcuts.
 *
 * Decoding is a strict allow-list: only the fixed tokens below and `scene:<id>` (id of letters, digits, `-` and `_`,
 * at most 64 chars) are accepted; anything else is `null`. No other data (URIs, key names, package names) is read.
 */
object QuickActionCodec {
    const val POWER_TOGGLE = "power_toggle"
    const val POWER_ON = "power_on"
    const val POWER_OFF = "power_off"
    const val MUTE = "mute"
    const val VOLUME_UP = "volume_up"
    const val VOLUME_DOWN = "volume_down"
    const val CHANNEL_UP = "channel_up"
    const val CHANNEL_DOWN = "channel_down"
    private const val SCENE_PREFIX = "scene:"

    private val SCENE_ID = Regex("[A-Za-z0-9_-]{1,64}")

    private val fixed: Map<String, QuickAction> = mapOf(
        POWER_TOGGLE to QuickAction.PowerToggle,
        POWER_ON to QuickAction.PowerOn,
        POWER_OFF to QuickAction.PowerOff,
        MUTE to QuickAction.Mute,
        VOLUME_UP to QuickAction.VolumeUp,
        VOLUME_DOWN to QuickAction.VolumeDown,
        CHANNEL_UP to QuickAction.Key(RemoteKey.CHANNEL_UP),
        CHANNEL_DOWN to QuickAction.Key(RemoteKey.CHANNEL_DOWN),
    )

    /** Token for running the scene [macroId]. */
    fun scene(macroId: String): String = SCENE_PREFIX + macroId

    /** The token of [action], or `null` if it has no string form (other keys, apps). */
    fun encode(action: QuickAction): String? = when (action) {
        is QuickAction.RunMacro -> action.id.takeIf { SCENE_ID.matches(it) }?.let(::scene)
        else -> fixed.entries.firstOrNull { it.value == action }?.key
    }

    /**
     * Parses [raw] when it is one of [allowed] tokens (scene tokens need [allowScenes]); `null` otherwise.
     * [allowed] defaults to every fixed token.
     */
    fun decode(raw: String?, allowed: Set<String> = fixed.keys, allowScenes: Boolean = true): QuickAction? {
        if (raw == null || raw.length > SCENE_PREFIX.length + 64) return null
        if (raw.startsWith(SCENE_PREFIX)) {
            val id = raw.removePrefix(SCENE_PREFIX)
            return if (allowScenes && SCENE_ID.matches(id)) QuickAction.RunMacro(id) else null
        }
        return if (raw in allowed) fixed[raw] else null
    }
}

/**
 * Scenes to surface outside the app (dynamic shortcuts, widget): the most recently run first, then the others in
 * the user's order, at most [max]. Deleted scenes in [recentIds] are skipped.
 */
fun pickQuickScenes(macros: List<Macro>, recentIds: List<String>, max: Int): List<Macro> {
    if (max <= 0) return emptyList()
    val byId = macros.associateBy { it.id }
    val recent = recentIds.distinct().mapNotNull(byId::get)
    return (recent + macros.filterNot { it in recent }).take(max)
}
