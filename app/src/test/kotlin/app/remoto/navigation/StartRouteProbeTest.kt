package app.remoto.navigation

import app.remoto.core.model.ConnectionState
import app.remoto.core.model.TvError
import app.remoto.core.model.TvProtocol
import app.remoto.testing.FakeFactory
import app.remoto.testing.sessionManager
import app.remoto.testing.tvDevice
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Test

class StartRouteProbeTest {
    private val tv = tvDevice(id = "fire", protocol = TvProtocol.FIRE_TV)

    @Test
    fun `a TV that needs pairing starts on the pairing screen`() = runTest {
        val manager = sessionManager(FakeFactory(TvProtocol.FIRE_TV) { connectResults += TvError.PairingRequired })
        assertThat(resolveStartRoute(Remote("fire"), listOf(tv), manager)).isEqualTo(Pairing("fire"))
    }

    @Test
    fun `a connected TV starts on its remote and keeps the connection`() = runTest {
        val manager = sessionManager(FakeFactory(TvProtocol.FIRE_TV))
        assertThat(resolveStartRoute(Remote("fire"), listOf(tv), manager)).isEqualTo(Remote("fire"))
        assertThat(manager.state.value).isEqualTo(ConnectionState.Connected)
        assertThat(manager.device.value?.id).isEqualTo("fire")
    }

    @Test
    fun `a slow TV starts on its remote after the timeout`() = runTest {
        val manager = sessionManager(FakeFactory(TvProtocol.FIRE_TV) { connectDelayMs = 10_000 })
        assertThat(resolveStartRoute(Remote("fire"), listOf(tv), manager)).isEqualTo(Remote("fire"))
        assertThat(currentTime).isAtMost(START_PROBE_TIMEOUT_MS)
    }

    @Test
    fun `an unreachable TV starts on its remote`() = runTest {
        val manager = sessionManager(FakeFactory(TvProtocol.FIRE_TV) { connectResults += TvError.Unreachable })
        assertThat(resolveStartRoute(Remote("fire"), listOf(tv), manager)).isEqualTo(Remote("fire"))
    }

    @Test
    fun `other start routes are untouched and nothing is selected`() = runTest {
        val manager = sessionManager(FakeFactory(TvProtocol.FIRE_TV))
        assertThat(resolveStartRoute(BrandPicker, emptyList(), manager)).isEqualTo(BrandPicker)
        assertThat(manager.device.value).isNull()
    }
}
