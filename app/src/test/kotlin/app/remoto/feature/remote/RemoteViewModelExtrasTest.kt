package app.remoto.feature.remote

import app.cash.turbine.test
import app.remoto.core.connection.TvSessionManager
import app.remoto.core.input.VolumeKeyRouter
import app.remoto.core.model.Favorite
import app.remoto.core.model.KeyAction
import app.remoto.core.model.KnownApp
import app.remoto.core.model.Macro
import app.remoto.core.model.MacroStep
import app.remoto.core.model.RemoteKey
import app.remoto.core.model.TvCapability
import app.remoto.core.model.TvProtocol
import app.remoto.feature.voice.VoiceCommand
import app.remoto.feature.voice.VoiceFeedback
import app.remoto.testing.FakeFactory
import app.remoto.testing.FakeMacroRepository
import app.remoto.testing.FakeNetworkMonitor
import app.remoto.testing.FakeSleepScheduler
import app.remoto.testing.FakeTvRepository
import app.remoto.testing.MainDispatcherRule
import app.remoto.testing.fakeSettings
import app.remoto.testing.homeTvDetector
import app.remoto.testing.remoteViewModel
import app.remoto.testing.sessionManager
import app.remoto.testing.tvDevice
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test

class RemoteViewModelExtrasTest {

    @get:Rule
    val main = MainDispatcherRule()

    private val caps = setOf(TvCapability.KEYS, TvCapability.TEXT_INPUT, TvCapability.APP_LAUNCH, TvCapability.VOLUME_SET)
    private val factory = FakeFactory(TvProtocol.ANDROID_TV_REMOTE_V2, caps)
    private val repository = FakeTvRepository(listOf(tvDevice(id = "tv-1"), tvDevice(id = "tv-2", host = "192.168.1.41").copy(name = "Camera")))
    private val macros = FakeMacroRepository(listOf(Macro("m1", "Serata film", steps = listOf(MacroStep.LaunchApp(KnownApp.NETFLIX)))))
    private val network = FakeNetworkMonitor()
    private val scheduler = FakeSleepScheduler()
    private lateinit var manager: TvSessionManager

    private fun TestScope.started(reachable: Set<String> = setOf("tv-1")): RemoteViewModel {
        manager = sessionManager(factory, network = network)
        val vm = remoteViewModel(
            manager, repository, network, fakeSettings(), VolumeKeyRouter(),
            macros = macros, detector = homeTvDetector(repository, reachable), sleepScheduler = scheduler,
        )
        vm.onStart()
        runCurrent()
        return vm
    }

    private fun pressed() = factory.created.flatMap { c -> c.keys.filter { it.second == KeyAction.PRESS }.map { it.first } }

    @Test
    fun `voice commands reach the TV`() = runTest {
        val vm = started()
        assertThat(vm.onVoiceResult("apri YouTube")).isEqualTo(VoiceFeedback.Done(VoiceCommand.LaunchApp(KnownApp.YOUTUBE)))
        vm.onVoiceResult("volume 20")
        vm.onVoiceResult("canale 12")
        vm.onVoiceResult("cerca Dune")
        advanceUntilIdle()
        assertThat(factory.last.apps).containsExactly(KnownApp.YOUTUBE)
        assertThat(factory.last.volumeSets).containsExactly(20)
        assertThat(pressed()).containsAtLeast(RemoteKey.DIGIT_1, RemoteKey.DIGIT_2, RemoteKey.SEARCH).inOrder()
        assertThat(factory.last.texts).containsExactly("Dune")
    }

    @Test
    fun `voice scenes and unknown phrases`() = runTest {
        val vm = started()
        assertThat(vm.onVoiceResult("avvia serata film")).isEqualTo(VoiceFeedback.Done(VoiceCommand.RunMacro("Serata film")))
        advanceTimeBy(10_000) // the runner works in the background scope
        assertThat(factory.last.apps).containsExactly(KnownApp.NETFLIX)
        assertThat(vm.onVoiceResult("avvia la scena cena")).isEqualTo(VoiceFeedback.MacroNotFound("cena"))
        assertThat(vm.onVoiceResult("fai il caffè")).isEqualTo(VoiceFeedback.NotUnderstood("fai il caffè"))
    }

    @Test
    fun `voice needs a connection`() = runTest {
        val vm = started()
        manager.disconnect()
        runCurrent()
        assertThat(vm.onVoiceResult("muto")).isInstanceOf(VoiceFeedback.Failed::class.java)
    }

    @Test
    fun `favorites are persisted and opened`() = runTest {
        val vm = started()
        vm.addFavorite(Favorite.App("a", KnownApp.RAIPLAY))
        vm.addFavorite(Favorite.Channel("c", "Rai 1", "21"))
        runCurrent()
        assertThat(vm.uiState.value.favorites.map { it.id }).containsExactly("a", "c").inOrder()
        vm.moveFavorite("c", -1)
        runCurrent()
        assertThat(vm.uiState.value.favorites.map { it.id }).containsExactly("c", "a").inOrder()
        vm.openFavorite(vm.uiState.value.favorites.first())
        vm.openFavorite(vm.uiState.value.favorites.last())
        advanceUntilIdle()
        assertThat(pressed()).containsExactly(RemoteKey.DIGIT_2, RemoteKey.DIGIT_1, RemoteKey.OK).inOrder()
        assertThat(factory.last.apps).containsExactly(KnownApp.RAIPLAY)
        vm.removeFavorite("a")
        runCurrent()
        assertThat(vm.uiState.value.favorites.map { it.id }).containsExactly("c")
    }

    @Test
    fun `sleep timer is scheduled for this TV and can be cancelled`() = runTest {
        val vm = started()
        vm.startSleepTimer(30, fadeVolume = true)
        runCurrent()
        assertThat(scheduler.scheduled.single().first).isEqualTo("tv-1")
        assertThat(vm.uiState.value.sleepTimer?.deviceId).isEqualTo("tv-1")
        vm.cancelSleepTimer()
        runCurrent()
        assertThat(vm.uiState.value.sleepTimer).isNull()
    }

    @Test
    fun `scenes show up and run`() = runTest {
        val vm = started()
        assertThat(vm.uiState.value.macros.map { it.name }).containsExactly("Serata film")
        vm.runMacro("m1")
        advanceTimeBy(10_000)
        assertThat(factory.last.apps).containsExactly(KnownApp.NETFLIX)
    }

    @Test
    fun `auto-detect switches to the home TV when the selected one does not answer`() = runTest {
        val unreachable = FakeFactory(TvProtocol.ANDROID_TV_REMOTE_V2, caps) { repeat(50) { connectResults += app.remoto.core.model.TvError.Unreachable } }
        manager = sessionManager(unreachable, network = network)
        val vm = remoteViewModel(manager, repository, network, fakeSettings(), VolumeKeyRouter(), detector = homeTvDetector(repository, setOf("tv-2")))
        vm.events.test {
            vm.onStart()
            runCurrent()
            assertThat(awaitItem()).isEqualTo(RemoteEvent.SwitchTv("tv-2", "Camera"))
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `pointer moves are summed while queued, click flushes them first`() = runTest {
        val pointerFactory = FakeFactory(TvProtocol.ANDROID_TV_REMOTE_V2, caps + TvCapability.POINTER)
        manager = sessionManager(pointerFactory, network = network)
        val memory = TouchpadModeMemory()
        val vm = remoteViewModel(manager, repository, network, fakeSettings(), VolumeKeyRouter(), touchpadModes = memory)
        vm.onStart()
        runCurrent()
        assertThat(vm.uiState.value.touchpadModeUi.showModeToggle).isTrue()

        vm.movePointer(3, 1)
        vm.movePointer(4, -2)
        vm.scrollPointer(0, 30)
        vm.pointerClick()
        vm.movePointer(0, 0) // ignored
        advanceUntilIdle()
        // Moves may be merged (when one is still queued) but never lost or reordered around the click.
        val calls = pointerFactory.last.pointer
        val moves = calls.filter { it.startsWith("move") }.map { it.split(" ").let { (_, x, y) -> x.toInt() to y.toInt() } }
        assertThat(moves.sumOf { it.first } to moves.sumOf { it.second }).isEqualTo(7 to -1)
        assertThat(calls.takeLast(2)).containsExactly("scroll 0 30", "click").inOrder()

        vm.movePointer(1, 1)
        advanceUntilIdle()
        assertThat(pointerFactory.last.pointer.last()).isEqualTo("move 1 1")

        vm.setTouchpadMode(TouchpadMode.POINTER)
        runCurrent()
        assertThat(vm.uiState.value.touchpadModeUi.mode).isEqualTo(TouchpadMode.POINTER)
        // Remembered per TV for the app session: a new remote for the same TV starts in pointer mode.
        val again = remoteViewModel(manager, repository, network, fakeSettings(), VolumeKeyRouter(), touchpadModes = memory)
        runCurrent()
        assertThat(again.uiState.value.touchpadMode).isEqualTo(TouchpadMode.POINTER)
    }

    @Test
    fun `pointer on a TV without it reports unsupported, keypad offered for every protocol`() = runTest {
        val vm = started()
        assertThat(vm.uiState.value.touchpadModeUi.showPointerUnsupportedHint).isTrue()
        assertThat(vm.uiState.value.hasDigitKeys).isTrue()
        vm.events.test {
            vm.movePointer(5, 5)
            advanceUntilIdle()
            assertThat(awaitItem()).isEqualTo(RemoteEvent.Error(app.remoto.core.ui.UiError.UNSUPPORTED))
            cancelAndIgnoreRemainingEvents()
        }
        // The queue is not stuck: the next move is tried again.
        vm.movePointer(1, 0)
        advanceUntilIdle()
        assertThat(factory.last.pointer).isEmpty()
    }
}
