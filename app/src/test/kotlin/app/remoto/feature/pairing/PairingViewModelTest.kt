package app.remoto.feature.pairing

import androidx.lifecycle.SavedStateHandle
import app.cash.turbine.test
import app.remoto.core.connection.TvSessionManager
import app.remoto.core.model.ConnectionState
import app.remoto.core.model.PairingMethod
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
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test

class PairingViewModelTest {

    @get:Rule
    val main = MainDispatcherRule()

    private val repository = FakeTvRepository(listOf(tvDevice(id = "tv-1")))
    private val settings = fakeSettings()
    private val network = FakeNetworkMonitor()
    private var fetchedFrom = 0

    private fun TestScope.viewModel(factory: FakeFactory): Pair<PairingViewModel, TvSessionManager> {
        val manager = sessionManager(factory, network = network)
        val vm = PairingViewModel(
            SavedStateHandle(mapOf("deviceId" to "tv-1")),
            repository,
            manager,
            network,
            settings,
            { fetchedFrom++; "AA:BB:CC:DD:EE:FF" },
        )
        runCurrent()
        return vm to manager
    }

    private fun needsPairing() = FakeFactory(TvProtocol.ANDROID_TV_REMOTE_V2) { connectResults += TvError.PairingRequired }

    @Test
    fun `happy path pairs, stores the MAC, marks connected and opens the remote`() = runTest {
        val factory = needsPairing()
        val (vm, manager) = viewModel(factory)
        val state = vm.uiState.value
        assertThat(state.step).isEqualTo(PairingStep.ENTER_CODE)
        assertThat(state.method).isEqualTo(PairingMethod.CODE_ON_TV)
        assertThat(state.codeFormat).isEqualTo(CodeFormat.HEX_6)

        vm.onCodeChange("a1b-2c3zz9")
        assertThat(vm.uiState.value.code).isEqualTo("A1B2C3")
        assertThat(vm.uiState.value.canSubmit).isTrue()

        vm.events.test {
            vm.submit()
            runCurrent()
            assertThat(awaitItem()).isEqualTo(PairingEvent.OpenRemote("tv-1"))
        }
        assertThat(vm.uiState.value.step).isEqualTo(PairingStep.PAIRED)
        assertThat(manager.state.value).isEqualTo(ConnectionState.Connected)
        assertThat(repository.get("tv-1")?.macAddress).isEqualTo("AA:BB:CC:DD:EE:FF")
        assertThat(repository.connectedMarks).containsExactly("tv-1")
        assertThat(settings.selectedDeviceId.first()).isEqualTo("tv-1")
        assertThat(fetchedFrom).isEqualTo(1)
    }

    @Test
    fun `wrong code shows the error and lets the user retype`() = runTest {
        val (vm, _) = viewModel(needsPairing())
        vm.onCodeChange("FFFFFF")
        vm.submit()
        runCurrent()
        val state = vm.uiState.value
        assertThat(state.step).isEqualTo(PairingStep.ENTER_CODE)
        assertThat(state.error).isEqualTo(UiError.PAIRING_REJECTED)
        assertThat(state.code).isEmpty()
        vm.onCodeChange("A1")
        assertThat(vm.uiState.value.error).isNull()
    }

    @Test
    fun `new code asks the TV again`() = runTest {
        val factory = needsPairing()
        val (vm, _) = viewModel(factory)
        vm.requestNewCode()
        assertThat(factory.last.startPairingCalls).isEqualTo(2)
        assertThat(vm.uiState.value.step).isEqualTo(PairingStep.ENTER_CODE)
    }

    @Test
    fun `unreachable TV during submit fails with a retryable error`() = runTest {
        val factory = needsPairing()
        val (vm, _) = viewModel(factory)
        factory.last.finishPairingError = TvError.Unreachable
        vm.onCodeChange("A1B2C3")
        vm.submit()
        runCurrent()
        assertThat(vm.uiState.value.step).isEqualTo(PairingStep.FAILED)
        assertThat(vm.uiState.value.error).isEqualTo(UiError.TV_UNREACHABLE)

        factory.last.finishPairingError = null
        vm.retry()
        assertThat(vm.uiState.value.step).isEqualTo(PairingStep.ENTER_CODE)
    }

    @Test
    fun `unreachable TV while connecting is shown while the session retries`() = runTest {
        val factory = FakeFactory(TvProtocol.ANDROID_TV_REMOTE_V2) { connectResults += TvError.Unreachable }
        val (vm, _) = viewModel(factory)
        assertThat(vm.uiState.value.error).isEqualTo(UiError.TV_UNREACHABLE)
        assertThat(vm.uiState.value.step).isEqualTo(PairingStep.CONNECTING) // the session keeps retrying
    }

    @Test
    fun `bravia asks for a 4 digit PIN`() = runTest {
        repository.upsert(tvDevice(id = "tv-1", protocol = TvProtocol.SONY_BRAVIA))
        val (vm, _) = viewModel(FakeFactory(TvProtocol.SONY_BRAVIA) { connectResults += TvError.PairingRequired })
        assertThat(vm.uiState.value.codeFormat).isEqualTo(CodeFormat.DIGITS_4)
    }

    @Test
    fun `already paired TV goes straight to the remote`() = runTest {
        val (vm, _) = viewModel(FakeFactory(TvProtocol.ANDROID_TV_REMOTE_V2))
        vm.events.test {
            assertThat(awaitItem()).isEqualTo(PairingEvent.OpenRemote("tv-1"))
        }
    }

    private fun acceptOnTv(configure: app.remoto.testing.FakeTvController.() -> Unit = {}) = FakeFactory(TvProtocol.FIRE_TV) {
        connectResults += TvError.PairingRequired
        pairingMethod = PairingMethod.ACCEPT_ON_TV
        pairingCode = ""
        configure()
    }

    @Test
    fun `accept on TV waits for the user and then opens the remote`() = runTest {
        repository.upsert(tvDevice(id = "tv-1", protocol = TvProtocol.FIRE_TV))
        val factory = acceptOnTv()
        val manager = sessionManager(factory, network = network)
        val vm = PairingViewModel(SavedStateHandle(mapOf("deviceId" to "tv-1")), repository, manager, network, settings, { null })
        vm.events.test {
            runCurrent()
            assertThat(awaitItem()).isEqualTo(PairingEvent.OpenRemote("tv-1"))
        }
        assertThat(vm.uiState.value.step).isEqualTo(PairingStep.PAIRED)
        assertThat(vm.uiState.value.method).isEqualTo(PairingMethod.ACCEPT_ON_TV)
        assertThat(manager.state.value).isEqualTo(ConnectionState.Connected)
    }

    @Test
    fun `accept on TV refused or timed out offers a retry that asks the TV again`() = runTest {
        repository.upsert(tvDevice(id = "tv-1", protocol = TvProtocol.FIRE_TV))
        val factory = acceptOnTv { finishPairingError = TvError.PairingRejected }
        val (vm, _) = viewModel(factory)
        assertThat(vm.uiState.value.step).isEqualTo(PairingStep.FAILED)
        assertThat(vm.uiState.value.error).isEqualTo(UiError.NOT_CONFIRMED_ON_TV)
        assertThat(factory.last.startPairingCalls).isEqualTo(1)

        factory.last.finishPairingError = null
        vm.events.test {
            vm.retry()
            runCurrent()
            assertThat(awaitItem()).isEqualTo(PairingEvent.OpenRemote("tv-1"))
        }
        assertThat(factory.last.startPairingCalls).isEqualTo(2)
    }

    @Test
    fun `fire tv with ADB debugging off shows the guide error`() = runTest {
        repository.upsert(tvDevice(id = "tv-1", protocol = TvProtocol.FIRE_TV))
        val (vm, _) = viewModel(FakeFactory(TvProtocol.FIRE_TV) { connectResults += TvError.Protocol("adb_disabled") })
        assertThat(vm.uiState.value.error).isEqualTo(UiError.ADB_DISABLED)
        assertThat(vm.uiState.value.error?.showsFireTvGuide).isTrue()
    }
}
