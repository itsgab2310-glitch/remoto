package app.remoto.feature.macros

import app.remoto.core.model.KeyAction
import app.remoto.core.model.KnownApp
import app.remoto.core.model.Macro
import app.remoto.core.model.MacroStep
import app.remoto.core.model.RemoteKey
import app.remoto.core.model.TvCapability
import app.remoto.core.model.TvError
import app.remoto.core.model.TvProtocol
import app.remoto.core.model.VolumeState
import app.remoto.core.ui.UiError
import app.remoto.testing.FakeFactory
import app.remoto.testing.FakeMacroRepository
import app.remoto.testing.FakeTvRepository
import app.remoto.testing.macroRunner
import app.remoto.testing.sessionManager
import app.remoto.testing.tvDevice
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class MacroRunnerTest {

    private val allCaps = setOf(TvCapability.KEYS, TvCapability.TEXT_INPUT, TvCapability.APP_LAUNCH, TvCapability.VOLUME_SET)
    private val tvs = FakeTvRepository(listOf(tvDevice(id = "tv-1", mac = "AA:BB:CC:DD:EE:FF")))
    private val macros = FakeMacroRepository()

    private fun TestScope.runner(factory: FakeFactory, wol: MutableList<String> = mutableListOf()) =
        macroRunner(sessionManager(factory, wolPackets = wol), macros, tvs)

    private fun macro(vararg steps: MacroStep) = Macro("m1", "Serata film", steps = steps.toList())

    private fun FakeFactory.keysSent() = created.flatMap { c -> c.keys.filter { it.second == KeyAction.PRESS }.map { it.first } }

    @Test
    fun `runs every step in order`() = runTest {
        val factory = FakeFactory(TvProtocol.ANDROID_TV_REMOTE_V2, allCaps)
        val runner = runner(factory)
        val result = runner.execute(
            macro(MacroStep.LaunchApp(KnownApp.NETFLIX), MacroStep.Key(RemoteKey.DIGIT_1, repeat = 2), MacroStep.SetVolume(20), MacroStep.Text("ciao")),
        )
        assertThat(result).isEqualTo(MacroResult.Success)
        assertThat(factory.last.apps).containsExactly(KnownApp.NETFLIX)
        assertThat(factory.keysSent()).containsExactly(RemoteKey.DIGIT_1, RemoteKey.DIGIT_1)
        assertThat(factory.last.volumeSets).containsExactly(20)
        assertThat(factory.last.texts).containsExactly("ciao")
        assertThat(runner.state.value).isEqualTo(MacroRunState.Done("m1", "Serata film"))
        // The result stays visible for a moment, then the runner is idle again.
        advanceTimeBy(MacroTiming().resultVisibleMs + 1)
        assertThat(runner.state.value).isEqualTo(MacroRunState.Idle)
    }

    @Test
    fun `waits between steps and honours wait steps`() = runTest {
        val factory = FakeFactory(TvProtocol.ANDROID_TV_REMOTE_V2, allCaps)
        val runner = runner(factory)
        val start = currentTime
        runner.execute(macro(MacroStep.LaunchApp(KnownApp.YOUTUBE), MacroStep.Wait(5_000), MacroStep.Key(RemoteKey.OK)))
        // App launch gap, then the 5 s wait (no extra gap after a wait).
        assertThat(currentTime - start).isEqualTo(MacroTiming().afterAppMs + 5_000)
    }

    @Test
    fun `power on wakes the TV and waits until it is connected`() = runTest {
        val wol = mutableListOf<String>()
        // The TV refuses connections while it boots.
        val factory = FakeFactory(TvProtocol.ANDROID_TV_REMOTE_V2, allCaps) { repeat(4) { connectResults += TvError.Unreachable } }
        val runner = runner(factory, wol)
        val states = mutableListOf<MacroRunState>()
        backgroundScope.launch { runner.state.collect { states += it } }
        val result = runner.execute(macro(MacroStep.PowerOn, MacroStep.LaunchApp(KnownApp.NETFLIX)))
        assertThat(result).isEqualTo(MacroResult.Success)
        assertThat(wol).isNotEmpty()
        assertThat(factory.last.apps).containsExactly(KnownApp.NETFLIX)
        assertThat(states).contains(MacroRunState.Running("m1", "Serata film", 0, 2, waitingForTv = true))
    }

    @Test
    fun `power on gives up after the timeout`() = runTest {
        val factory = FakeFactory(TvProtocol.ANDROID_TV_REMOTE_V2, allCaps) { repeat(500) { connectResults += TvError.Unreachable } }
        val runner = runner(factory)
        val start = currentTime
        val result = runner.execute(macro(MacroStep.PowerOn, MacroStep.LaunchApp(KnownApp.NETFLIX)))
        assertThat(result).isEqualTo(MacroResult.Failed(0, UiError.TV_UNREACHABLE))
        assertThat(currentTime - start).isAtLeast(MacroTiming().powerOnTimeoutMs)
        assertThat(factory.created.flatMap { it.apps }).isEmpty()
        assertThat(runner.state.value).isEqualTo(MacroRunState.Failed("m1", "Serata film", 0, UiError.TV_UNREACHABLE))
    }

    @Test
    fun `pairing required fails fast`() = runTest {
        val factory = FakeFactory(TvProtocol.ANDROID_TV_REMOTE_V2, allCaps) { connectResults += TvError.PairingRequired }
        val result = runner(factory).execute(macro(MacroStep.Key(RemoteKey.OK)))
        assertThat(result).isEqualTo(MacroResult.Failed(0, UiError.PAIRING_REQUIRED))
    }

    @Test
    fun `a failing command stops the macro with a typed error`() = runTest {
        val factory = FakeFactory(TvProtocol.ANDROID_TV_REMOTE_V2, allCaps)
        val runner = runner(factory)
        val first = runner.execute(macro(MacroStep.Key(RemoteKey.HOME)))
        assertThat(first).isEqualTo(MacroResult.Success)
        factory.last.commandError = TvError.Unsupported(TvCapability.APP_LAUNCH)
        val result = runner.execute(macro(MacroStep.Wait(10), MacroStep.LaunchApp(KnownApp.NETFLIX), MacroStep.Key(RemoteKey.OK)))
        assertThat(result).isEqualTo(MacroResult.Failed(1, UiError.UNSUPPORTED))
    }

    @Test
    fun `volume is stepped when the TV cannot set it`() = runTest {
        val factory = FakeFactory(TvProtocol.ANDROID_TV_REMOTE_V2, setOf(TvCapability.KEYS))
        val runner = runner(factory)
        runner.execute(macro(MacroStep.Key(RemoteKey.HOME)))
        factory.last.volume.value = VolumeState(level = 17, max = 100, muted = false)
        runner.execute(macro(MacroStep.SetVolume(20)))
        assertThat(factory.keysSent().count { it == RemoteKey.VOLUME_UP }).isEqualTo(3)
        factory.last.volume.value = null
        assertThat(runner.execute(macro(MacroStep.SetVolume(20)))).isEqualTo(MacroResult.Failed(0, UiError.UNSUPPORTED))
    }

    @Test
    fun `cancel stops the macro`() = runTest {
        val factory = FakeFactory(TvProtocol.ANDROID_TV_REMOTE_V2, allCaps)
        val runner = runner(factory)
        runner.run(macro(MacroStep.Key(RemoteKey.HOME), MacroStep.Wait(10_000), MacroStep.Key(RemoteKey.OK)))
        advanceTimeBy(2_000)
        assertThat(runner.state.value).isInstanceOf(MacroRunState.Running::class.java)
        runner.cancel()
        advanceTimeBy(20_000)
        runCurrent()
        assertThat(factory.keysSent()).containsExactly(RemoteKey.HOME)
        assertThat(runner.state.value).isEqualTo(MacroRunState.Idle)
    }

    @Test
    fun `starting a macro cancels the running one`() = runTest {
        val factory = FakeFactory(TvProtocol.ANDROID_TV_REMOTE_V2, allCaps)
        val runner = runner(factory)
        runner.run(macro(MacroStep.Wait(10_000), MacroStep.Key(RemoteKey.OK)))
        advanceTimeBy(1_000)
        runner.run(Macro("m2", "Buonanotte", steps = listOf(MacroStep.Key(RemoteKey.BACK))))
        advanceTimeBy(20_000)
        assertThat(factory.keysSent()).containsExactly(RemoteKey.BACK)
    }

    @Test
    fun `run by id`() = runTest {
        val factory = FakeFactory(TvProtocol.ANDROID_TV_REMOTE_V2, allCaps)
        macros.save(Macro("night", "Buonanotte", steps = listOf(MacroStep.PowerOff)))
        val runner = runner(factory)
        assertThat(runner.executeById("night")).isEqualTo(MacroResult.Success)
        assertThat(factory.keysSent()).containsExactly(RemoteKey.POWER_OFF)
        assertThat(runner.executeById("missing")).isEqualTo(MacroResult.Failed(-1, UiError.MACRO_NOT_FOUND))
    }

    @Test
    fun `no saved TV`() = runTest {
        val factory = FakeFactory(TvProtocol.ANDROID_TV_REMOTE_V2, allCaps)
        val runner = macroRunner(sessionManager(factory), macros, FakeTvRepository())
        assertThat(runner.execute(macro(MacroStep.PowerOff))).isEqualTo(MacroResult.Failed(-1, UiError.NO_TV))
    }

    @Test
    fun `targets the macro's own TV`() = runTest {
        val other = tvDevice(id = "tv-2", host = "192.168.1.41")
        val repo = FakeTvRepository(listOf(tvDevice(id = "tv-1"), other))
        val factory = FakeFactory(TvProtocol.ANDROID_TV_REMOTE_V2, allCaps)
        val manager = sessionManager(factory)
        val runner = macroRunner(manager, macros, repo)
        runner.execute(Macro("m", "x", deviceId = "tv-2", steps = listOf(MacroStep.Key(RemoteKey.OK))))
        assertThat(manager.device.value?.id).isEqualTo("tv-2")
        assertThat(factory.last.device.host).isEqualTo("192.168.1.41")
    }
}
