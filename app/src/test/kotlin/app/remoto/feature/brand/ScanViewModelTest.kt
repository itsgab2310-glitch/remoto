package app.remoto.feature.brand

import androidx.lifecycle.SavedStateHandle
import app.cash.turbine.test
import app.remoto.core.model.DiscoveredTv
import app.remoto.core.model.DiscoverySource
import app.remoto.core.model.TvBrand
import app.remoto.core.model.TvProtocol
import app.remoto.feature.devices.SaveDiscoveredTv
import app.remoto.navigation.ARG_BRAND
import app.remoto.testing.FakeDiscovery
import app.remoto.testing.FakeTvRepository
import app.remoto.testing.MainDispatcherRule
import app.remoto.testing.tvDevice
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test

class ScanViewModelTest {

    @get:Rule
    val main = MainDispatcherRule()

    private val repository = FakeTvRepository(listOf(tvDevice(id = "saved", host = "192.168.1.40")))
    private val discovery = FakeDiscovery()
    private val fire = DiscoveredTv("Fire TV", "192.168.1.60", TvProtocol.FIRE_TV, TvBrand.AMAZON, source = DiscoverySource.MDNS)
    private val sony = DiscoveredTv("BRAVIA", "192.168.1.50", TvProtocol.ANDROID_TV_REMOTE_V2, TvBrand.SONY, source = DiscoverySource.MDNS)
    private val alreadySaved = sony.copy(host = "192.168.1.40")

    private fun viewModel(brand: BrandChoice) =
        ScanViewModel(SavedStateHandle(mapOf(ARG_BRAND to brand.name)), repository, discovery, SaveDiscoveredTv(repository))

    @Test
    fun `filters to the brand, hides saved TVs and reveals the rest on show all`() = runTest {
        val vm = viewModel(BrandChoice.SONY)
        vm.uiState.test {
            vm.startScan()
            discovery.emit(listOf(fire, sony, alreadySaved))
            var state = awaitItem()
            while (state.matching.isEmpty()) state = awaitItem()
            assertThat(state.visible).containsExactly(sony)
            assertThat(state.others).containsExactly(fire)
            vm.showAll()
            assertThat(awaitItem().visible).containsExactly(sony, fire).inOrder()
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun `other shows everything and adding saves and opens pairing`() = runTest {
        val vm = viewModel(BrandChoice.OTHER)
        assertThat(vm.brand).isEqualTo(BrandChoice.OTHER)
        vm.add(fire)
        val event = vm.events.first()
        assertThat(repository.devices.first().first { it.id == event.deviceId }.host).isEqualTo(fire.host)
    }
}
