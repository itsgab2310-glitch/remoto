package app.remoto.feature.devices

import app.cash.turbine.test
import app.remoto.core.model.TvProtocol
import app.remoto.testing.FakeCredentialStore
import app.remoto.testing.FakeDiscovery
import app.remoto.testing.FakeFactory
import app.remoto.testing.FakeTvRepository
import app.remoto.testing.MainDispatcherRule
import app.remoto.testing.discoveredTv
import app.remoto.testing.fakeSettings
import app.remoto.testing.forgetTvs
import app.remoto.testing.sessionManager
import app.remoto.testing.tvDevice
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test

class DevicesViewModelTest {

    @get:Rule
    val main = MainDispatcherRule()

    private val saved = tvDevice(id = "tv-1", host = "192.168.1.40")
    private val repository = FakeTvRepository(listOf(saved))
    private val discovery = FakeDiscovery()
    private val credentials = FakeCredentialStore()
    private val settings = fakeSettings()

    private fun TestScope.viewModel(): DevicesViewModel {
        val manager = sessionManager(FakeFactory(TvProtocol.ANDROID_TV_REMOTE_V2))
        return DevicesViewModel(
            repository,
            discovery,
            SaveDiscoveredTv(repository),
            forgetTvs(repository, credentials, settings, manager = manager),
        )
    }

    @Test
    fun `exposes saved TVs and filters discovered ones already saved`() = runTest {
        val vm = viewModel()
        vm.uiState.test {
            val loaded = awaitItem()
            assertThat(loaded.isLoading).isFalse()
            assertThat(loaded.saved).containsExactly(saved)
            vm.startScan()
            assertThat(awaitItem().isScanning).isTrue()
            discovery.emit(listOf(discoveredTv(host = "192.168.1.40"), discoveredTv(host = "192.168.1.50")))
            val state = awaitItem()
            assertThat(state.discovered.map { it.host }).containsExactly("192.168.1.50")
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `scan stops on request and after the scan window`() = runTest {
        val vm = viewModel()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }
        vm.startScan()
        assertThat(discovery.isActive).isTrue()
        vm.stopScan()
        assertThat(discovery.isActive).isFalse()
        assertThat(vm.uiState.value.isScanning).isFalse()

        vm.startScan()
        advanceTimeBy(DevicesViewModel.SCAN_WINDOW_MS - 1)
        assertThat(discovery.isActive).isTrue()
        advanceTimeBy(2)
        runCurrent()
        assertThat(discovery.isActive).isFalse()
        assertThat(vm.uiState.value.isScanning).isFalse()
    }

    @Test
    fun `saving a discovered TV copies its fields and opens pairing`() = runTest {
        val vm = viewModel()
        vm.events.test {
            vm.saveDiscovered(discoveredTv(host = "192.168.1.50"))
            val event = awaitItem() as DevicesEvent.OpenPairing
            val device = repository.get(event.deviceId)!!
            assertThat(device.host).isEqualTo("192.168.1.50")
            assertThat(device.name).isEqualTo("BRAVIA XR")
            assertThat(device.model).isEqualTo("XR-55A80L")
            assertThat(device.port).isEqualTo(6466)
            assertThat(device.protocol).isEqualTo(TvProtocol.ANDROID_TV_REMOTE_V2)
            assertThat(device.secondaryProtocols).containsExactly(TvProtocol.SONY_BRAVIA)
        }
    }

    @Test
    fun `saving a host that is already saved reuses it`() = runTest {
        val vm = viewModel()
        vm.events.test {
            vm.saveDiscovered(discoveredTv(host = saved.host))
            assertThat(awaitItem()).isEqualTo(DevicesEvent.OpenPairing(saved.id))
        }
        assertThat(repository.state.value).hasSize(1)
    }

    @Test
    fun `select opens the remote`() = runTest {
        val vm = viewModel()
        vm.events.test {
            vm.select("tv-1")
            assertThat(awaitItem()).isEqualTo(DevicesEvent.OpenRemote("tv-1"))
        }
    }

    @Test
    fun `rename trims and ignores blank names, icon is stored by key`() = runTest {
        val vm = viewModel()
        vm.rename("tv-1", "  Camera  ")
        vm.rename("tv-1", "   ")
        vm.setIcon("tv-1", DeviceIcon.BEDROOM)
        val device = repository.get("tv-1")!!
        assertThat(device.name).isEqualTo("Camera")
        assertThat(device.iconKey).isEqualTo("bedroom")
    }

    @Test
    fun `delete removes the TV, its secrets and the selection`() = runTest {
        settings.setSelectedDeviceId("tv-1")
        val vm = viewModel()
        vm.delete("tv-1")
        assertThat(repository.state.value).isEmpty()
        // tv-1 was the last Android TV: the shared client certificate goes too. No Fire TV was involved.
        assertThat(credentials.removedScopes).containsExactly("androidtv/tv-1", "bravia:tv-1", "androidtv")
        assertThat(credentials.removedScopes).doesNotContain("firetv")
        assertThat(settings.selectedDeviceId.first()).isNull()
    }
}
