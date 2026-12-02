package app.remoto.feature.system.tile

import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import app.remoto.R
import app.remoto.core.model.ConnectionState
import app.remoto.core.model.PowerState
import app.remoto.feature.system.QuickAction
import app.remoto.feature.system.QuickFeedback
import app.remoto.feature.system.QuickStatus
import app.remoto.feature.system.systemEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/** The Quick Settings tiles Remoto offers. */
enum class QuickTileKind(
    @param:StringRes @get:StringRes val labelRes: Int,
    @param:DrawableRes @get:DrawableRes val iconRes: Int,
    val action: QuickAction,
) {
    POWER(R.string.quick_tile_power, R.drawable.ic_quick_tv, QuickAction.PowerToggle),
    MUTE(R.string.quick_tile_mute, R.drawable.ic_quick_mute, QuickAction.Mute),
    VOLUME_UP(R.string.quick_tile_volume_up, R.drawable.ic_quick_volume_up, QuickAction.VolumeUp),
    VOLUME_DOWN(R.string.quick_tile_volume_down, R.drawable.ic_quick_volume_down, QuickAction.VolumeDown),
}

/** Platform-independent tile state (mapped to `Tile.STATE_*`). */
enum class QuickTileState { ACTIVE, INACTIVE, UNAVAILABLE }

/** What a tile shows: its state, and the TV name as subtitle (`null` = "no TV"). */
data class QuickTileModel(val state: QuickTileState, val deviceName: String?)

/**
 * Tile state for [kind] from the quick-action [status]:
 * - no saved TV: unavailable;
 * - power: active while the TV is known to be on (connected and not in standby);
 * - mute: active while the TV reports it is muted;
 * - volume: plain buttons, always inactive (neutral).
 */
fun quickTileModel(kind: QuickTileKind, status: QuickStatus): QuickTileModel {
    val device = status.device ?: return QuickTileModel(QuickTileState.UNAVAILABLE, null)
    val active = when (kind) {
        QuickTileKind.POWER -> status.connection == ConnectionState.Connected && status.power != PowerState.STANDBY
        QuickTileKind.MUTE -> status.muted == true
        QuickTileKind.VOLUME_UP, QuickTileKind.VOLUME_DOWN -> false
    }
    return QuickTileModel(if (active) QuickTileState.ACTIVE else QuickTileState.INACTIVE, device.name)
}

/**
 * Base Quick Settings tile: shows the [QuickStatus] while the panel is open and runs [QuickTileKind.action] through
 * `QuickActions` on tap (in the application scope, so closing the panel does not cut the command). Failures show a
 * short toast. A long press opens the app (MainActivity handles `QS_TILE_PREFERENCES`).
 */
abstract class QuickTileService(private val kind: QuickTileKind) : TileService() {
    private var listening: CoroutineScope? = null

    override fun onStartListening() {
        super.onStartListening()
        listening?.cancel()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        listening = scope
        val quickActions = systemEntryPoint(this).quickActions()
        scope.launch {
            try {
                quickActions.status.collect { render(quickTileModel(kind, it)) }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                render(QuickTileModel(QuickTileState.INACTIVE, null))
            }
        }
    }

    override fun onStopListening() {
        listening?.cancel()
        listening = null
        super.onStopListening()
    }

    override fun onClick() {
        super.onClick()
        val app = applicationContext
        systemEntryPoint(app).quickActions().dispatch(kind.action) { QuickFeedback.show(app, it) }
    }

    override fun onDestroy() {
        listening?.cancel()
        listening = null
        super.onDestroy()
    }

    private fun render(model: QuickTileModel) {
        val tile = qsTile ?: return
        tile.label = getString(kind.labelRes)
        tile.icon = Icon.createWithResource(this, kind.iconRes)
        tile.state = when (model.state) {
            QuickTileState.ACTIVE -> Tile.STATE_ACTIVE
            QuickTileState.INACTIVE -> Tile.STATE_INACTIVE
            QuickTileState.UNAVAILABLE -> Tile.STATE_UNAVAILABLE
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) tile.subtitle = model.deviceName ?: getString(R.string.quick_no_tv)
        tile.contentDescription = getString(kind.labelRes) + (model.deviceName?.let { ", $it" } ?: "")
        tile.updateTile()
    }
}

class PowerTileService : QuickTileService(QuickTileKind.POWER)

class MuteTileService : QuickTileService(QuickTileKind.MUTE)

class VolumeUpTileService : QuickTileService(QuickTileKind.VOLUME_UP)

class VolumeDownTileService : QuickTileService(QuickTileKind.VOLUME_DOWN)
