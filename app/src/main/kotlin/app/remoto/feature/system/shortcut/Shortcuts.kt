package app.remoto.feature.system.shortcut

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import app.remoto.R
import app.remoto.core.data.macro.MacroRepository
import app.remoto.core.data.settings.SettingsRepository
import app.remoto.core.model.Macro
import app.remoto.di.ApplicationScope
import app.remoto.feature.system.QuickAction
import app.remoto.feature.system.QuickActionCodec
import app.remoto.feature.system.QuickFeedback
import app.remoto.feature.system.pickQuickScenes
import app.remoto.feature.system.systemEntryPoint
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/** Intent contract of the launcher shortcuts (static ones in `res/xml/shortcuts.xml` use the same strings). */
object ShortcutIntents {
    /** Headless command: handled by [ShortcutActivity]. */
    const val ACTION_QUICK = "app.remoto.action.QUICK"
    const val EXTRA_QUICK_ACTION = "app.remoto.extra.QUICK_ACTION"

    /** Opens the remote and starts listening for a voice command (handled by MainActivity). */
    const val ACTION_VOICE = "app.remoto.action.VOICE"

    /** Opens the remote (handled by MainActivity; the start destination is already the remote). */
    const val ACTION_REMOTE = "app.remoto.action.REMOTE"

    /** Headless shortcut commands: power toggle, mute and scenes. Nothing else is accepted. */
    private val HEADLESS_TOKENS = setOf(QuickActionCodec.POWER_TOGGLE, QuickActionCodec.MUTE)

    /** The command a headless shortcut intent asks for, or `null` if the intent is not one of ours / not allowed. */
    fun parseQuick(action: String?, token: String?): QuickAction? =
        if (action != ACTION_QUICK) null else QuickActionCodec.decode(token, allowed = HEADLESS_TOKENS, allowScenes = true)

    /** Explicit intent running the scene [macroId] from a dynamic shortcut. */
    fun sceneIntent(context: Context, macroId: String): Intent =
        Intent(context, ShortcutActivity::class.java)
            .setAction(ACTION_QUICK)
            .putExtra(EXTRA_QUICK_ACTION, QuickActionCodec.scene(macroId))
}

/** One-shot requests from launcher shortcuts to the UI (e.g. "start voice once the remote is showing"). */
object LaunchRequests {
    private val _voice = MutableStateFlow(false)

    /** A voice command was asked for and not yet started. */
    val voice: StateFlow<Boolean> = _voice.asStateFlow()

    /** Records what [action] (an incoming MainActivity intent action) asks for. Unknown actions are ignored. */
    fun handle(action: String?) {
        if (action == ShortcutIntents.ACTION_VOICE) _voice.value = true
    }

    fun consumeVoice() {
        _voice.value = false
    }
}

/**
 * Invisible, never-shown activity behind the headless shortcuts (power, mute, scenes): validates the intent against
 * the allow-list, hands the command to `QuickActions` (application scope) and finishes at once. Failures show a
 * toast. Not exported: launchers start shortcut intents with the app's own identity.
 */
class ShortcutActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val action = ShortcutIntents.parseQuick(intent?.action, intent?.getStringExtra(ShortcutIntents.EXTRA_QUICK_ACTION))
        if (action != null && savedInstanceState == null) {
            val app = applicationContext
            systemEntryPoint(app).quickActions().dispatch(action) { QuickFeedback.show(app, it) }
        }
        finish()
    }
}

/** Dynamic shortcut ids are `scene_<macro id>`. */
internal const val SCENE_SHORTCUT_PREFIX = "scene_"

/** How many scenes get a dynamic launcher shortcut (with the 4 static ones, launchers show ~4–5 in total). */
const val MAX_SCENE_SHORTCUTS = 2

/** Ids of the dynamic shortcuts for [macros] and [recentIds]: [MAX_SCENE_SHORTCUTS] most recent scenes. */
fun sceneShortcutMacros(macros: List<Macro>, recentIds: List<String>): List<Macro> =
    pickQuickScenes(macros.filter { QuickActionCodec.encode(QuickAction.RunMacro(it.id)) != null }, recentIds, MAX_SCENE_SHORTCUTS)

/**
 * Keeps the dynamic "scene" shortcuts in sync with the saved scenes and the recently run ones; disables pinned
 * shortcuts of deleted scenes and drops them from the recent list.
 */
@Singleton
class DynamicShortcutsUpdater @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val macros: MacroRepository,
    private val settings: SettingsRepository,
    @param:ApplicationScope private val scope: CoroutineScope,
) {
    fun start() {
        scope.launch {
            combine(macros.macros, settings.recentMacroIds) { all, recent -> all to recent }
                .distinctUntilChanged()
                .collect { (all, recent) ->
                    runCatching { publish(all, recent) }
                    runCatching { settings.retainRecentMacros(all.map { it.id }.toSet()) }
                }
        }
    }

    private fun publish(all: List<Macro>, recent: List<String>) {
        val chosen = sceneShortcutMacros(all, recent)
        val shortcuts = chosen.mapIndexed { rank, macro -> sceneShortcut(macro, rank) }
        ShortcutManagerCompat.setDynamicShortcuts(context, shortcuts)
        // Pinned shortcuts of scenes that no longer exist: grey them out with a message instead of failing silently.
        val existing = all.map { SCENE_SHORTCUT_PREFIX + it.id }.toSet()
        val pinned = ShortcutManagerCompat.getShortcuts(context, ShortcutManagerCompat.FLAG_MATCH_PINNED)
            .map { it.id }
            .filter { it.startsWith(SCENE_SHORTCUT_PREFIX) }
        val gone = pinned.filterNot { it in existing }
        if (gone.isNotEmpty()) ShortcutManagerCompat.disableShortcuts(context, gone, context.getString(R.string.shortcut_disabled))
        // Scenes brought back (e.g. by a backup restore) get their pinned shortcut working again.
        val back = all.filter { SCENE_SHORTCUT_PREFIX + it.id in pinned }
        if (back.isNotEmpty()) ShortcutManagerCompat.enableShortcuts(context, back.map(::sceneShortcut))
    }

    private fun sceneShortcut(macro: Macro, rank: Int = 0): ShortcutInfoCompat =
        ShortcutInfoCompat.Builder(context, SCENE_SHORTCUT_PREFIX + macro.id)
            .setShortLabel(macro.name.take(SHORT_LABEL_MAX).ifBlank { context.getString(R.string.shortcut_remote_short) })
            .setLongLabel(context.getString(R.string.shortcut_scene_long, macro.name))
            .setIcon(IconCompat.createWithResource(context, R.drawable.ic_shortcut_scene))
            .setIntent(ShortcutIntents.sceneIntent(context, macro.id))
            .setRank(rank)
            .build()

    private companion object {
        const val SHORT_LABEL_MAX = 25
    }
}
