package app.remoto.feature.remote

import android.view.KeyEvent
import androidx.lifecycle.SavedStateHandle
import app.cash.turbine.test
import app.remoto.core.connection.TvSessionManager
import app.remoto.core.input.VolumeKeyRouter
import app.remoto.core.model.ConnectionState
import app.remoto.core.model.KeyAction
import app.remoto.core.model.KnownApp
import app.remoto.core.model.PowerState
import app.remoto.core.model.RemoteKey
import app.remoto.core.model.TvError
import app.remoto.core.model.TvProtocol
import app.remoto.core.ui.UiError
import app.remoto.testing.FakeFactory
import app.remoto.testing.FakeNetworkMonitor
import app.remoto.testing.FakeTvRepository
import app.remoto.testing.MainDispatcherRule
import app.remoto.testing.fakeSettings
import app.remoto.testing.sessionManager
import app.remoto.testing.tvDevice
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test

class RemoteViewModelTest {

    @get:Rule
    val main = MainDispatcherRule()

    private val repository = FakeTvRepository(listOf(tvDevice(id = "tv-1", mac = "AA:BB:CC:DD:EE:FF")))
    private val settings = fakeSettings()
    private val network = FakeNetworkMonitor()
    private val router = VolumeKeyRouter()
    private val wolPackets = mutableListOf<String>()
    private val factory = FakeFactory(TvProtocol.ANDROID_TV_REMOTE_V2)
    private lateinit var manager: TvSessionManager

    private fun TestScope.started(): RemoteViewModel {
        manager = sessionManager(factory, network = network, wolPackets = wolPackets)
        val vm = RemoteViewModel(
            SavedStateHandle(mapOf("deviceId" to "tv-1")),
            repository,
            manager,
            network,
            settings,
            ConnectionKeepAlive(manager, backgroundScope),
            router,
        )
        vm.onStart()
        runCurrent()
        return vm
    }

    @Test
    fun `start connects, exposes state and marks the TV connected and selected`() = runTest {
        val vm = started()
        val state = vm.uiState.value
        assertThat(state.device?.id).isEqualTo("tv-1")
        assertThat(state.isConnected).isTrue()
        assertThat(state.connectionUi).isEqualTo(ConnectionUi.CONNECTED)
        assertThat(state.capabilities).isNotEmpty()
        assertThat(repository.connectedMarks).contains("tv-1")
        assertThat(settings.selectedDeviceId.first()).isEqualTo("tv-1")

        factory.last.volume.value = app.remoto.core.model.VolumeState(12, 100, false)
        assertThat(vm.uiState.value.volume?.level).isEqualTo(12)
    }

    @Test
    fun `commands reach the TV in order`() = runTest {
        val vm = started()
        vm.key(RemoteKey.UP)
        vm.key(RemoteKey.OK)
        vm.sendText("ciao")
        vm.sendText("")
        vm.launchApp(KnownApp.RAIPLAY)
        runCurrent()
        val tv = factory.last
        assertThat(tv.keys).containsExactly(RemoteKey.UP to KeyAction.PRESS, RemoteKey.OK to KeyAction.PRESS).inOrder()
        assertThat(tv.texts).containsExactly("ciao")
        assertThat(tv.apps).containsExactly(KnownApp.RAIPLAY)
    }

    @Test
    fun `a failing command becomes an error event`() = runTest {
        val vm = started()
        factory.last.commandError = TvError.Unsupported(app.remoto.core.model.TvCapability.VOLUME_SET)
        vm.events.test {
            vm.setVolume(30)
            runCurrent()
            assertThat(awaitItem()).isEqualTo(RemoteEvent.Error(UiError.UNSUPPORTED))
        }
    }

    @Test
    fun `commands while disconnected are not queued and report why`() = runTest {
        factory.created.clear()
        val failing = FakeFactory(TvProtocol.ANDROID_TV_REMOTE_V2) { connectResults += TvError.Unreachable }
        manager = sessionManager(failing, network = network)
        val vm = RemoteViewModel(
            SavedStateHandle(mapOf("deviceId" to "tv-1")), repository, manager, network, settings,
            ConnectionKeepAlive(manager, backgroundScope), router,
        )
        vm.onStart()
        runCurrent()
        assertThat(vm.uiState.value.connectionUi).isEqualTo(ConnectionUi.CONNECTING)
        vm.events.test {
            vm.key(RemoteKey.HOME)
            assertThat(awaitItem()).isEqualTo(RemoteEvent.Error(UiError.TV_UNREACHABLE))
        }
        advanceTimeBy(1_001)
        runCurrent()
        assertThat(vm.uiState.value.isConnected).isTrue()
        runCurrent()
        assertThat(failing.last.keys).isEmpty()
    }

    @Test
    fun `power toggle sends POWER when on and wakes the TV when in standby`() = runTest {
        val vm = started()
        vm.powerToggle()
        runCurrent()
        assertThat(factory.last.keys).containsExactly(RemoteKey.POWER to KeyAction.PRESS)

        factory.last.powerState.value = PowerState.STANDBY
        vm.powerToggle()
        runCurrent()
        assertThat(wolPackets).isNotEmpty()
        assertThat(factory.last.powerOnCalls).isEqualTo(1)
    }

    @Test
    fun `volume keys go to the TV only when enabled and connected`() = runTest {
        val vm = started()
        assertThat(router.onKeyEvent(KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.ACTION_DOWN, 0, 0)).isTrue()
        assertThat(router.onKeyEvent(KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.ACTION_UP, 0, 10)).isTrue()
        runCurrent()
        assertThat(factory.last.keys).containsExactly(RemoteKey.VOLUME_UP to KeyAction.PRESS)

        settings.setVolumeKeysControlTv(false)
        assertThat(router.onKeyEvent(KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.ACTION_DOWN, 0, 100)).isFalse()

        settings.setVolumeKeysControlTv(true)
        vm.onStop()
        assertThat(router.onKeyEvent(KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.ACTION_DOWN, 0, 200)).isFalse()
    }

    @Test
    fun `leaving the screen disconnects after the grace period, returning reconnects`() = runTest {
        val vm = started()
        vm.onStop()
        advanceTimeBy(ConnectionKeepAlive.GRACE_PERIOD_MS - 1)
        runCurrent()
        assertThat(manager.state.value).isEqualTo(ConnectionState.Connected)

        vm.onStart() // back before the timeout: nothing happens
        advanceTimeBy(ConnectionKeepAlive.GRACE_PERIOD_MS)
        runCurrent()
        assertThat(manager.state.value).isEqualTo(ConnectionState.Connected)

        vm.onStop()
        advanceTimeBy(ConnectionKeepAlive.GRACE_PERIOD_MS + 1)
        runCurrent()
        assertThat(manager.state.value).isEqualTo(ConnectionState.Disconnected)
        assertThat(vm.uiState.value.connectionUi).isEqualTo(ConnectionUi.OFFLINE)

        vm.onStart()
        runCurrent()
        assertThat(manager.state.value).isEqualTo(ConnectionState.Connected)
    }

    @Test
    fun `lost connection shows reconnecting`() = runTest {
        val vm = started()
        factory.last.connectResults += TvError.Unreachable
        factory.last.connectionState.value = ConnectionState.Failed(TvError.Unreachable)
        runCurrent()
        assertThat(vm.uiState.value.connectionUi).isEqualTo(ConnectionUi.RECONNECTING)
    }

    @Test
    fun `pairing required while visible asks to open pairing`() = runTest {
        factory.created.clear()
        val needsPairing = FakeFactory(TvProtocol.ANDROID_TV_REMOTE_V2) { connectResults += TvError.PairingRequired }
        manager = sessionManager(needsPairing, network = network)
        val vm = RemoteViewModel(
            SavedStateHandle(mapOf("deviceId" to "tv-1")), repository, manager, network, settings,
            ConnectionKeepAlive(manager, backgroundScope), router,
        )
        vm.events.test {
            vm.onStart()
            runCurrent()
            assertThat(awaitItem()).isEqualTo(RemoteEvent.OpenPairing("tv-1"))
            assertThat(vm.uiState.value.connectionUi).isEqualTo(ConnectionUi.PAIRING_NEEDED)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `deleting the TV asks to leave`() = runTest {
        val vm = started()
        vm.events.test {
            repository.delete("tv-1")
            assertThat(awaitItem()).isEqualTo(RemoteEvent.DeviceRemoved)
        }
    }
}
