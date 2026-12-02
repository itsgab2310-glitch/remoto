package app.remoto.feature.system

import app.remoto.core.model.ConnectionState
import app.remoto.core.model.Macro
import app.remoto.core.model.PowerState
import app.remoto.core.model.RemoteKey
import app.remoto.core.model.TvError
import app.remoto.feature.system.shortcut.MAX_SCENE_SHORTCUTS
import app.remoto.feature.system.shortcut.ShortcutIntents
import app.remoto.feature.system.shortcut.sceneShortcutMacros
import app.remoto.feature.system.tile.QuickTileKind
import app.remoto.feature.system.tile.QuickTileModel
import app.remoto.feature.system.tile.QuickTileState
import app.remoto.feature.system.tile.quickTileModel
import app.remoto.testing.tvDevice
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class SystemSurfacesLogicTest {

    // --- Codec / shortcut allow-list ---

    @Test
    fun `codec round-trips every fixed token and scenes`() {
        val actions = listOf(
            QuickAction.PowerToggle, QuickAction.PowerOn, QuickAction.PowerOff, QuickAction.Mute, QuickAction.VolumeUp,
            QuickAction.VolumeDown, QuickAction.Key(RemoteKey.CHANNEL_UP), QuickAction.Key(RemoteKey.CHANNEL_DOWN),
            QuickAction.RunMacro("3f1c2a9e-0b7d-4e5a-9c1f-2d3e4f5a6b7c"),
        )
        actions.forEach { assertThat(QuickActionCodec.decode(QuickActionCodec.encode(it))).isEqualTo(it) }
        // No string form for arbitrary keys or apps: they never travel in intents.
        assertThat(QuickActionCodec.encode(QuickAction.Key(RemoteKey.HOME))).isNull()
        assertThat(QuickActionCodec.encode(QuickAction.RunMacro("bad id!"))).isNull()
    }

    @Test
    fun `codec rejects anything outside the allow-list`() {
        listOf(null, "", "POWER_TOGGLE", "power", "volume_up ", "key:HOME", "app:netflix", "scene:", "scene:../x", "scene:a b",
            "scene:" + "a".repeat(65), "x".repeat(10_000)).forEach {
            assertThat(QuickActionCodec.decode(it)).isNull()
        }
        assertThat(QuickActionCodec.decode("mute", allowed = setOf("volume_up"))).isNull()
        assertThat(QuickActionCodec.decode("scene:abc", allowScenes = false)).isNull()
    }

    @Test
    fun `headless shortcuts accept only power, mute and scenes with the right action`() {
        assertThat(ShortcutIntents.parseQuick(ShortcutIntents.ACTION_QUICK, "power_toggle")).isEqualTo(QuickAction.PowerToggle)
        assertThat(ShortcutIntents.parseQuick(ShortcutIntents.ACTION_QUICK, "mute")).isEqualTo(QuickAction.Mute)
        assertThat(ShortcutIntents.parseQuick(ShortcutIntents.ACTION_QUICK, "scene:m-1")).isEqualTo(QuickAction.RunMacro("m-1"))
        // Valid tokens elsewhere, but not allowed from a shortcut.
        assertThat(ShortcutIntents.parseQuick(ShortcutIntents.ACTION_QUICK, "power_off")).isNull()
        assertThat(ShortcutIntents.parseQuick(ShortcutIntents.ACTION_QUICK, "volume_up")).isNull()
        assertThat(ShortcutIntents.parseQuick(ShortcutIntents.ACTION_QUICK, null)).isNull()
        // Wrong or missing intent action.
        assertThat(ShortcutIntents.parseQuick("android.intent.action.VIEW", "mute")).isNull()
        assertThat(ShortcutIntents.parseQuick(null, "mute")).isNull()
    }

    // --- Scene selection (dynamic shortcuts, widget) ---

    private val macros = listOf(Macro("a", "Film"), Macro("b", "Notizie"), Macro("c", "Musica"), Macro("d", "Bimbi"))

    @Test
    fun `scene shortcuts are the most recent scenes first`() {
        assertThat(sceneShortcutMacros(macros, listOf("c", "a", "b")).map { it.id }).containsExactly("c", "a").inOrder()
        assertThat(MAX_SCENE_SHORTCUTS).isEqualTo(2)
    }

    @Test
    fun `scene shortcuts skip deleted scenes and fill with the saved order`() {
        assertThat(sceneShortcutMacros(macros, listOf("gone", "d")).map { it.id }).containsExactly("d", "a").inOrder()
        assertThat(sceneShortcutMacros(macros, emptyList()).map { it.id }).containsExactly("a", "b").inOrder()
        assertThat(sceneShortcutMacros(emptyList(), listOf("a"))).isEmpty()
        assertThat(pickQuickScenes(macros, listOf("b", "b", "c"), 3).map { it.id }).containsExactly("b", "c", "a").inOrder()
        assertThat(pickQuickScenes(macros, listOf("b"), 0)).isEmpty()
    }

    @Test
    fun `target is the selected TV, else the session one, else the most recently connected`() {
        val saved = listOf(tvDevice(id = "a").copy(lastConnectedAt = 5), tvDevice(id = "b").copy(lastConnectedAt = 50), tvDevice(id = "c"))
        assertThat(pickTarget("c", "a", saved)?.id).isEqualTo("c")
        assertThat(pickTarget("gone", "a", saved)?.id).isEqualTo("a")
        assertThat(pickTarget(null, null, saved)?.id).isEqualTo("b")
        assertThat(pickTarget(null, null, emptyList())).isNull()
    }

    // --- Tile state mapping ---

    private val tv = tvDevice()

    @Test
    fun `tiles are unavailable without a TV`() {
        QuickTileKind.entries.forEach {
            assertThat(quickTileModel(it, QuickStatus())).isEqualTo(QuickTileModel(QuickTileState.UNAVAILABLE, null))
        }
    }

    @Test
    fun `power tile is active only while the TV is known to be on`() {
        fun power(status: QuickStatus) = quickTileModel(QuickTileKind.POWER, status).state
        assertThat(power(QuickStatus(tv))).isEqualTo(QuickTileState.INACTIVE)
        assertThat(power(QuickStatus(tv, ConnectionState.Connecting))).isEqualTo(QuickTileState.INACTIVE)
        assertThat(power(QuickStatus(tv, ConnectionState.Failed(TvError.Unreachable, willRetry = true)))).isEqualTo(QuickTileState.INACTIVE)
        assertThat(power(QuickStatus(tv, ConnectionState.Connected, PowerState.ON))).isEqualTo(QuickTileState.ACTIVE)
        assertThat(power(QuickStatus(tv, ConnectionState.Connected, PowerState.UNKNOWN))).isEqualTo(QuickTileState.ACTIVE)
        assertThat(power(QuickStatus(tv, ConnectionState.Connected, PowerState.STANDBY))).isEqualTo(QuickTileState.INACTIVE)
        assertThat(quickTileModel(QuickTileKind.POWER, QuickStatus(tv)).deviceName).isEqualTo("Soggiorno")
    }

    @Test
    fun `mute tile follows the reported mute state, volume tiles stay neutral`() {
        val muted = QuickStatus(tv, ConnectionState.Connected, PowerState.ON, muted = true)
        assertThat(quickTileModel(QuickTileKind.MUTE, muted).state).isEqualTo(QuickTileState.ACTIVE)
        assertThat(quickTileModel(QuickTileKind.MUTE, muted.copy(muted = false)).state).isEqualTo(QuickTileState.INACTIVE)
        assertThat(quickTileModel(QuickTileKind.MUTE, muted.copy(muted = null)).state).isEqualTo(QuickTileState.INACTIVE)
        assertThat(quickTileModel(QuickTileKind.VOLUME_UP, muted).state).isEqualTo(QuickTileState.INACTIVE)
        assertThat(quickTileModel(QuickTileKind.VOLUME_DOWN, muted).state).isEqualTo(QuickTileState.INACTIVE)
    }

    @Test
    fun `tiles run the matching quick action`() {
        assertThat(QuickTileKind.POWER.action).isEqualTo(QuickAction.PowerToggle)
        assertThat(QuickTileKind.MUTE.action).isEqualTo(QuickAction.Mute)
        assertThat(QuickTileKind.VOLUME_UP.action).isEqualTo(QuickAction.VolumeUp)
        assertThat(QuickTileKind.VOLUME_DOWN.action).isEqualTo(QuickAction.VolumeDown)
    }
}
