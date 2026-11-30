package app.remoto.feature.devices

import app.cash.turbine.test
import app.remoto.core.model.TvProtocol
import app.remoto.discovery.manual.ManualTvProbe
import app.remoto.discovery.net.HttpResult
import app.remoto.discovery.net.LocalHttpClient
import app.remoto.testing.FakeTvRepository
import app.remoto.testing.MainDispatcherRule
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test

class AddManualViewModelTest {

    @get:Rule
    val main = MainDispatcherRule()

    private val noHttp = object : LocalHttpClient {
        override suspend fun get(url: String, timeoutMs: Int): HttpResult? = null
        override suspend fun post(url: String, body: String, contentType: String, timeoutMs: Int): HttpResult? = null
    }
    private val openPorts = mutableSetOf<Pair<String, Int>>()
    private val repository = FakeTvRepository()

    private fun viewModel() = AddManualViewModel(
        ManualTvProbe({ host, port, _ -> (host to port) in openPorts }, noHttp),
        SaveDiscoveredTv(repository),
    )

    @Test
    fun `invalid address is flagged and not probed`() = runTest {
        val vm = viewModel()
        vm.onInputChange("192.168.1")
        assertThat(vm.uiState.value.canProbe).isFalse()
        vm.probe()
        assertThat(vm.uiState.value.showInvalidAddress).isTrue()
        assertThat(vm.uiState.value.result).isEqualTo(ManualProbeResult.Idle)
        vm.onInputChange("192.168.1.4")
        assertThat(vm.uiState.value.showInvalidAddress).isFalse()
    }

    @Test
    fun `found TV can be saved and paired`() = runTest {
        openPorts += "192.168.1.40" to 6466
        val vm = viewModel()
        vm.onInputChange(" http://192.168.1.40/ ")
        vm.probe()
        val result = vm.uiState.value.result as ManualProbeResult.Found
        assertThat(vm.uiState.value.input).isEqualTo("192.168.1.40")
        assertThat(result.tvs.single().protocol).isEqualTo(TvProtocol.ANDROID_TV_REMOTE_V2)
        vm.events.test {
            vm.save(result.tvs.single())
            val id = awaitItem().deviceId
            assertThat(repository.get(id)?.host).isEqualTo("192.168.1.40")
        }
    }

    @Test
    fun `nothing answering gives nothing found`() = runTest {
        val vm = viewModel()
        vm.onInputChange("10.0.0.9")
        vm.probe()
        assertThat(vm.uiState.value.result).isEqualTo(ManualProbeResult.NothingFound)
    }
}
