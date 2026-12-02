package app.remoto.feature.system

import app.remoto.core.connection.TvSessionManager
import app.remoto.core.model.ConnectionState
import app.remoto.core.model.KeyAction
import app.remoto.core.model.KnownApp
import app.remoto.core.model.Macro
import app.remoto.core.model.MacroStep
import app.remoto.core.model.PowerState
import app.remoto.core.model.RemoteKey
import app.remoto.core.model.TvError
import app.remoto.core.model.TvProtocol
import app.remoto.core.ui.UiError
import app.remoto.feature.remote.ConnectionKeepAlive
import app.remoto.testing.FakeFactory
import app.remoto.testing.FakeMacroRepository
import app.remoto.testing.FakeTvRepository
import app.remoto.testing.fakeSettings
import app.remoto.testing.macroRunner
import app.remoto.testing.sessionManager
import app.remoto.testing.tvDevice
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class QuickActionsTest {

    private val timing = QuickActionTiming(connectTimeoutMs = 8_000, toggleProbeMs = 3_000, idleDisconnectMs = 20_000)

    private class Harness(
        val actions: QuickActions,
        val manager: TvSessionManager,
        val keepAlive: ConnectionKeepAlive,
        val settings: app.remoto.core.data.settings.SettingsRepository,
        val wol: MutableList<String>,
    )

    private fun TestScope.harness(
        factory: FakeFactory,
        tvs: FakeTvRepository,
        macros: FakeMacroRepository = FakeMacroRepository(),
    ): Harness {
        val wol = mutableListOf<String>()
        val manager = sessionManager(factory, wolPackets = wol)
        val settings = fakeSettings()
        val keepAlive = ConnectionKeepAlive(manager, backgroundScope)
        val runner = macroRunner(manager, macros, tvs, settings)
        return Harness(QuickActions(manager, tvs, settings, keepAlive, runner, backgroundScope, timing), manager, keepAlive, settings, wol)
    }

    private fun FakeFactory.pressed() = created.flatMap { c -> c.keys.filter { it.second == KeyAction.PRESS }.map { it.first } }

    @Test
    fun `no saved TV fails with NO_TV`() = runTest {
        val h = harness(FakeFactory(TvProtocol.ANDROID_TV_REMOTE_V2), FakeTvRepository())
        assertThat(h.actions.perform(QuickAction.Mute)).isEqualTo(QuickResult.Failed(UiError.NO_TV))
    }

    @Test
    fun `uses the selected TV, else the most recently connected one`() = runTest {
        val tvs = FakeTvRepository(
            listOf(
                tvDevice(id = "old").copy(lastConnectedAt = 10),
                tvDevice(id = "recent").copy(lastConnectedAt = 99),
                tvDevice(id = "never"),
            ),
        )
        val h = harness(FakeFactory(TvProtocol.ANDROID_TV_REMOTE_V2), tvs)
        assertThat(h.actions.targetDevice()?.id).isEqualTo("recent")
        h.settings.setSelectedDeviceId("old")
        assertThat(h.actions.targetDevice()?.id).isEqualTo("old")
        // A stale selection (TV deleted) falls back again.
        h.settings.setSelectedDeviceId("gone")
        assertThat(h.actions.targetDevice()?.id).isEqualTo("recent")
    }

    @Test
    fun `connects on demand and sends the key`() = runTest {
        val factory = FakeFactory(TvProtocol.ANDROID_TV_REMOTE_V2)
        val h = harness(factory, FakeTvRepository(listOf(tvDevice())))
        assertThat(h.actions.perform(QuickAction.VolumeUp)).isEqualTo(QuickResult.Done)
        assertThat(h.actions.perform(QuickAction.Mute)).isEqualTo(QuickResult.Done)
        assertThat(h.actions.perform(QuickAction.Key(RemoteKey.CHANNEL_UP))).isEqualTo(QuickResult.Done)
        assertThat(h.actions.perform(QuickAction.OpenApp(KnownApp.NETFLIX))).isEqualTo(QuickResult.Done)
        assertThat(factory.pressed()).containsExactly(RemoteKey.VOLUME_UP, RemoteKey.MUTE, RemoteKey.CHANNEL_UP).inOrder()
        assertThat(factory.last.apps).containsExactly(KnownApp.NETFLIX)
        // One session reused for the burst.
        assertThat(factory.created).hasSize(1)
    }

    @Test
    fun `disconnects after the idle time unless the app holds the connection`() = runTest {
        val factory = FakeFactory(TvProtocol.ANDROID_TV_REMOTE_V2)
        val h = harness(factory, FakeTvRepository(listOf(tvDevice())))
        h.actions.perform(QuickAction.VolumeDown)
        assertThat(h.manager.state.value).isEqualTo(ConnectionState.Connected)
        advanceTimeBy(timing.idleDisconnectMs - 1_000)
        assertThat(h.manager.state.value).isEqualTo(ConnectionState.Connected)
        advanceTimeBy(2_000)
        runCurrent()
        assertThat(h.manager.state.value).isEqualTo(ConnectionState.Disconnected)

        // The remote screen is open: the quick action must not close its connection.
        h.keepAlive.acquire()
        h.actions.perform(QuickAction.VolumeDown)
        advanceTimeBy(timing.idleDisconnectMs * 3)
        assertThat(h.manager.state.value).isEqualTo(ConnectionState.Connected)
    }

    @Test
    fun `unreachable TV fails after the connect timeout`() = runTest {
        val factory = FakeFactory(TvProtocol.ANDROID_TV_REMOTE_V2) { repeat(50) { connectResults += TvError.Unreachable } }
        val h = harness(factory, FakeTvRepository(listOf(tvDevice())))
        val start = currentTime
        assertThat(h.actions.perform(QuickAction.Mute)).isEqualTo(QuickResult.Failed(UiError.TV_UNREACHABLE))
        assertThat(currentTime - start).isEqualTo(timing.connectTimeoutMs)
    }

    @Test
    fun `pairing required is reported right away`() = runTest {
        val factory = FakeFactory(TvProtocol.ANDROID_TV_REMOTE_V2) { connectResults += TvError.PairingRequired }
        val h = harness(factory, FakeTvRepository(listOf(tvDevice())))
        assertThat(h.actions.perform(QuickAction.Mute)).isEqualTo(QuickResult.Failed(UiError.PAIRING_REQUIRED))
    }

    @Test
    fun `command errors are mapped`() = runTest {
        val factory = FakeFactory(TvProtocol.ANDROID_TV_REMOTE_V2) { commandError = TvError.Timeout }
        val h = harness(factory, FakeTvRepository(listOf(tvDevice())))
        assertThat(h.actions.perform(QuickAction.VolumeUp)).isEqualTo(QuickResult.Failed(UiError.TIMEOUT))
    }

    @Test
    fun `power on sends Wake-on-LAN without waiting for the TV`() = runTest {
        // The TV is off: it does not answer.
        val factory = FakeFactory(TvProtocol.ANDROID_TV_REMOTE_V2) { repeat(50) { connectResults += TvError.Unreachable } }
        val h = harness(factory, FakeTvRepository(listOf(tvDevice(mac = "AA:BB:CC:DD:EE:FF"))))
        assertThat(h.actions.perform(QuickAction.PowerOn)).isEqualTo(QuickResult.Done)
        assertThat(h.wol).isNotEmpty()
    }

    @Test
    fun `power on without MAC waits for the connection then uses the protocol`() = runTest {
        val factory = FakeFactory(TvProtocol.ANDROID_TV_REMOTE_V2)
        val h = harness(factory, FakeTvRepository(listOf(tvDevice())))
        assertThat(h.actions.perform(QuickAction.PowerOn)).isEqualTo(QuickResult.Done)
        assertThat(factory.last.powerOnCalls).isEqualTo(1)
    }

    @Test
    fun `power on without MAC on an unreachable TV is unreachable`() = runTest {
        val factory = FakeFactory(TvProtocol.ANDROID_TV_REMOTE_V2) { repeat(50) { connectResults += TvError.Unreachable } }
        val h = harness(factory, FakeTvRepository(listOf(tvDevice())))
        assertThat(h.actions.perform(QuickAction.PowerOn)).isEqualTo(QuickResult.Failed(UiError.TV_UNREACHABLE))
    }

    @Test
    fun `power toggle turns a running TV off`() = runTest {
        val factory = FakeFactory(TvProtocol.ANDROID_TV_REMOTE_V2) { powerState.value = PowerState.ON }
        val h = harness(factory, FakeTvRepository(listOf(tvDevice(mac = "AA:BB:CC:DD:EE:FF"))))
        assertThat(h.actions.perform(QuickAction.PowerToggle)).isEqualTo(QuickResult.Done)
        assertThat(factory.pressed()).containsExactly(RemoteKey.POWER)
        assertThat(h.wol).isEmpty()
    }

    @Test
    fun `power toggle wakes a TV that does not answer or is in standby`() = runTest {
        val off = FakeFactory(TvProtocol.ANDROID_TV_REMOTE_V2) { repeat(50) { connectResults += TvError.Unreachable } }
        val h = harness(off, FakeTvRepository(listOf(tvDevice(mac = "AA:BB:CC:DD:EE:FF"))))
        val start = currentTime
        assertThat(h.actions.perform(QuickAction.PowerToggle)).isEqualTo(QuickResult.Done)
        assertThat(currentTime - start).isEqualTo(timing.toggleProbeMs)
        assertThat(h.wol).isNotEmpty()
        assertThat(off.pressed()).isEmpty()

        val standby = FakeFactory(TvProtocol.ANDROID_TV_REMOTE_V2) { powerState.value = PowerState.STANDBY }
        val h2 = harness(standby, FakeTvRepository(listOf(tvDevice())))
        assertThat(h2.actions.perform(QuickAction.PowerToggle)).isEqualTo(QuickResult.Done)
        assertThat(standby.last.powerOnCalls).isEqualTo(1)
        assertThat(standby.pressed()).doesNotContain(RemoteKey.POWER)
    }

    @Test
    fun `power off sends the discrete key`() = runTest {
        val factory = FakeFactory(TvProtocol.ANDROID_TV_REMOTE_V2)
        val h = harness(factory, FakeTvRepository(listOf(tvDevice())))
        assertThat(h.actions.perform(QuickAction.PowerOff)).isEqualTo(QuickResult.Done)
        assertThat(factory.pressed()).containsExactly(RemoteKey.POWER_OFF)
    }

    @Test
    fun `runs scenes and records them as recent`() = runTest {
        val factory = FakeFactory(TvProtocol.ANDROID_TV_REMOTE_V2)
        val macros = FakeMacroRepository(listOf(Macro("m1", "Film", steps = listOf(MacroStep.Key(RemoteKey.HOME)))))
        val h = harness(factory, FakeTvRepository(listOf(tvDevice())), macros)
        assertThat(h.actions.perform(QuickAction.RunMacro("m1"))).isEqualTo(QuickResult.Done)
        assertThat(factory.pressed()).containsExactly(RemoteKey.HOME)
        assertThat(h.settings.recentMacroIds.first()).containsExactly("m1")
        assertThat(h.actions.perform(QuickAction.RunMacro("nope"))).isEqualTo(QuickResult.Failed(UiError.MACRO_NOT_FOUND))
    }

    @Test
    fun `dispatch reports the result`() = runTest {
        val h = harness(FakeFactory(TvProtocol.ANDROID_TV_REMOTE_V2), FakeTvRepository())
        var result: QuickResult? = null
        h.actions.dispatch(QuickAction.VolumeUp) { result = it }
        runCurrent()
        assertThat(result).isEqualTo(QuickResult.Failed(UiError.NO_TV))
    }
}
