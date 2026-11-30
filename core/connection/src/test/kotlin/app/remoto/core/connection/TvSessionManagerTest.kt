package app.remoto.core.connection

import app.cash.turbine.test
import app.remoto.core.model.ConnectionState
import app.remoto.core.model.PairingMethod
import app.remoto.core.model.TvCapability
import app.remoto.core.model.TvError
import app.remoto.core.model.TvException
import app.remoto.core.model.TvProtocol
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

class TvSessionManagerTest {

    private val androidTv = FakeFactory(TvProtocol.ANDROID_TV_REMOTE_V2)
    private val bravia = FakeFactory(TvProtocol.SONY_BRAVIA, setOf(TvCapability.VOLUME_SET))
    private val network = FakeNetworkMonitor()
    private val wolPackets = mutableListOf<String>()

    private fun TestScope.manager(
        factories: List<FakeFactory> = listOf(androidTv, bravia),
    ) = TvSessionManager(
        factories = factories.associateBy { it.protocol },
        scope = backgroundScope,
        networkMonitor = network,
        wakeOnLan = WakeOnLan({ _, address, port -> wolPackets += "$address:$port" }, { emptyList() }, StandardTestDispatcher(testScheduler)),
        backoff = noJitterBackoff(),
    )

    @Test
    fun `select connects and exposes the controller`() = runTest {
        val manager = manager()
        manager.state.test {
            assertThat(awaitItem()).isEqualTo(ConnectionState.Disconnected)
            manager.select(device())
            assertThat(awaitItem()).isEqualTo(ConnectionState.Connecting)
            assertThat(awaitItem()).isEqualTo(ConnectionState.Connected)
        }
        assertThat(manager.controller.value).isSameInstanceAs(androidTv.last)
        assertThat(manager.device.value).isEqualTo(device())
    }

    @Test
    fun `transient failures retry with exponential backoff`() = runTest {
        androidTv.created.clear()
        val factory = FakeFactory(TvProtocol.ANDROID_TV_REMOTE_V2) {
            connectResults.addAll(listOf(TvError.Unreachable, TvError.Timeout, TvError.Protocol("boom")))
        }
        val manager = manager(listOf(factory))
        manager.select(device())
        runCurrent()
        val tv = factory.last
        assertThat(tv.connectCalls).isEqualTo(1)
        assertThat(manager.state.value).isEqualTo(ConnectionState.Failed(TvError.Unreachable, willRetry = true))

        advanceTimeBy(999); runCurrent()
        assertThat(tv.connectCalls).isEqualTo(1)
        advanceTimeBy(1); runCurrent()
        assertThat(tv.connectCalls).isEqualTo(2)
        assertThat(manager.state.value).isEqualTo(ConnectionState.Failed(TvError.Timeout, willRetry = true))

        advanceTimeBy(2_000); runCurrent()
        assertThat(tv.connectCalls).isEqualTo(3)
        advanceTimeBy(3_999); runCurrent()
        assertThat(tv.connectCalls).isEqualTo(3)
        advanceTimeBy(1); runCurrent()
        assertThat(tv.connectCalls).isEqualTo(4)
        assertThat(manager.state.value).isEqualTo(ConnectionState.Connected)
    }

    @Test
    fun `backoff is capped at thirty seconds`() = runTest {
        val factory = FakeFactory(TvProtocol.ANDROID_TV_REMOTE_V2) { repeat(10) { connectResults += TvError.Unreachable } }
        val manager = manager(listOf(factory))
        manager.select(device())
        // 1 + 2 + 4 + 8 + 16 = 31 s for the first 6 attempts, then 30 s each.
        advanceTimeBy(31_000); runCurrent()
        assertThat(factory.last.connectCalls).isEqualTo(6)
        advanceTimeBy(29_999); runCurrent()
        assertThat(factory.last.connectCalls).isEqualTo(6)
        advanceTimeBy(1); runCurrent()
        assertThat(factory.last.connectCalls).isEqualTo(7)
    }

    @Test
    fun `pairing required is surfaced and not retried`() = runTest {
        val factory = FakeFactory(TvProtocol.ANDROID_TV_REMOTE_V2) {
            pairingMethod = PairingMethod.CODE_ON_TV
            connectResults += TvError.PairingRequired
        }
        val manager = manager(listOf(factory))
        manager.select(device())
        runCurrent()
        assertThat(manager.state.value).isEqualTo(ConnectionState.PairingRequired(PairingMethod.CODE_ON_TV))
        assertThat(factory.last.connectCalls).isEqualTo(1)
    }

    @Test
    fun `pairing rejected is surfaced and not retried`() = runTest {
        val factory = FakeFactory(TvProtocol.ANDROID_TV_REMOTE_V2) { connectResults += TvError.PairingRejected }
        val manager = manager(listOf(factory))
        manager.select(device())
        runCurrent()
        assertThat(manager.state.value).isEqualTo(ConnectionState.Failed(TvError.PairingRejected, willRetry = false))
        assertThat(factory.last.connectCalls).isEqualTo(1)
    }

    @Test
    fun `pairing passthrough connects on success and keeps asking on a wrong code`() = runTest {
        val factory = FakeFactory(TvProtocol.ANDROID_TV_REMOTE_V2) { connectResults += TvError.PairingRequired }
        val manager = manager(listOf(factory))
        manager.select(device())
        runCurrent()

        assertThat(manager.startPairing()).isEqualTo(PairingMethod.CODE_ON_TV)
        val wrong = runCatching { manager.finishPairing("0000") }.exceptionOrNull() as TvException
        assertThat(wrong.error).isEqualTo(TvError.PairingRejected)
        assertThat(manager.state.value).isEqualTo(ConnectionState.PairingRequired(PairingMethod.CODE_ON_TV))

        manager.finishPairing("1234")
        runCurrent()
        assertThat(manager.state.value).isEqualTo(ConnectionState.Connected)
        assertThat(factory.last.connectCalls).isEqualTo(1)
    }

    @Test
    fun `waits for the local network before connecting`() = runTest {
        network.isOnLocalNetwork.value = false
        val manager = manager()
        manager.select(device())
        advanceTimeBy(120_000); runCurrent()
        assertThat(androidTv.last.connectCalls).isEqualTo(0)
        assertThat(manager.state.value).isEqualTo(ConnectionState.Failed(TvError.Unreachable, willRetry = true))

        network.isOnLocalNetwork.value = true
        runCurrent()
        assertThat(manager.state.value).isEqualTo(ConnectionState.Connected)
    }

    @Test
    fun `network coming back cuts the backoff short`() = runTest {
        val factory = FakeFactory(TvProtocol.ANDROID_TV_REMOTE_V2) { repeat(5) { connectResults += TvError.Unreachable } }
        val manager = manager(listOf(factory))
        manager.select(device())
        advanceTimeBy(1_000 + 2_000 + 4_000); runCurrent() // 4 attempts, now waiting 8 s
        assertThat(factory.last.connectCalls).isEqualTo(4)

        network.isOnLocalNetwork.value = false
        runCurrent()
        network.isOnLocalNetwork.value = true
        runCurrent()
        assertThat(factory.last.connectCalls).isEqualTo(5)
    }

    @Test
    fun `retryNow skips the wait`() = runTest {
        val factory = FakeFactory(TvProtocol.ANDROID_TV_REMOTE_V2) { connectResults += TvError.Timeout }
        val manager = manager(listOf(factory))
        manager.select(device())
        runCurrent()
        manager.retryNow()
        runCurrent()
        assertThat(factory.last.connectCalls).isEqualTo(2)
        assertThat(manager.state.value).isEqualTo(ConnectionState.Connected)
    }

    @Test
    fun `lost connection is re-established silently`() = runTest {
        val manager = manager()
        manager.select(device())
        runCurrent()
        val tv = androidTv.last
        tv.drop()
        runCurrent()
        assertThat(manager.state.value).isEqualTo(ConnectionState.Failed(TvError.Unreachable, willRetry = true))
        advanceTimeBy(1_000); runCurrent()
        assertThat(tv.connectCalls).isEqualTo(2)
        assertThat(manager.state.value).isEqualTo(ConnectionState.Connected)
    }

    @Test
    fun `network loss while connected reconnects when it returns`() = runTest {
        val manager = manager()
        manager.select(device())
        runCurrent()
        network.isOnLocalNetwork.value = false
        runCurrent()
        assertThat(manager.state.value).isEqualTo(ConnectionState.Failed(TvError.Unreachable, willRetry = true))
        advanceTimeBy(60_000); runCurrent()
        assertThat(androidTv.last.connectCalls).isEqualTo(1)
        network.isOnLocalNetwork.value = true
        runCurrent()
        assertThat(androidTv.last.connectCalls).isEqualTo(2)
        assertThat(manager.state.value).isEqualTo(ConnectionState.Connected)
    }

    @Test
    fun `revoked pairing while connected stops the loop`() = runTest {
        val manager = manager()
        manager.select(device())
        runCurrent()
        androidTv.last.connectionState.value = ConnectionState.PairingRequired(PairingMethod.CODE_ON_TV)
        runCurrent()
        assertThat(manager.state.value).isEqualTo(ConnectionState.PairingRequired(PairingMethod.CODE_ON_TV))
        assertThat(androidTv.last.connectCalls).isEqualTo(1)
    }

    @Test
    fun `disconnect stops retrying and connect resumes`() = runTest {
        val factory = FakeFactory(TvProtocol.ANDROID_TV_REMOTE_V2) { repeat(3) { connectResults += TvError.Unreachable } }
        val manager = manager(listOf(factory))
        manager.select(device())
        runCurrent()
        manager.disconnect()
        advanceTimeBy(100_000); runCurrent()
        assertThat(factory.last.connectCalls).isEqualTo(1)
        assertThat(factory.last.disconnectCalls).isEqualTo(1)
        assertThat(manager.state.value).isEqualTo(ConnectionState.Disconnected)

        manager.connect()
        runCurrent()
        assertThat(factory.last.connectCalls).isEqualTo(2)
    }

    @Test
    fun `selecting another TV closes the previous session`() = runTest {
        val manager = manager()
        manager.select(device(id = "a"))
        runCurrent()
        val first = androidTv.last
        manager.select(device(id = "b"))
        runCurrent()
        assertThat(first.disconnectCalls).isEqualTo(1)
        assertThat(androidTv.created).hasSize(2)
        assertThat(manager.controller.value).isSameInstanceAs(androidTv.last)
        assertThat(manager.state.value).isEqualTo(ConnectionState.Connected)
    }

    @Test
    fun `selecting another TV never exposes the previous TV's state`() = runTest {
        val manager = manager()
        manager.select(device(id = "a"))
        runCurrent()
        assertThat(manager.state.value).isEqualTo(ConnectionState.Connected)
        manager.select(device(id = "b"))
        assertThat(manager.state.value).isEqualTo(ConnectionState.Connecting)
    }

    @Test
    fun `reselecting the same TV keeps the session`() = runTest {
        val manager = manager()
        manager.select(device())
        runCurrent()
        manager.select(device().copy(name = "Renamed"))
        runCurrent()
        assertThat(androidTv.created).hasSize(1)
        assertThat(manager.device.value?.name).isEqualTo("Renamed")
    }

    @Test
    fun `secondary protocols produce a composite controller`() = runTest {
        val manager = manager()
        manager.select(device(secondary = listOf(TvProtocol.SONY_BRAVIA)))
        runCurrent()
        assertThat(manager.controller.value).isInstanceOf(CompositeTvController::class.java)
        assertThat(bravia.last.device.protocol).isEqualTo(TvProtocol.SONY_BRAVIA)
        assertThat(bravia.last.device.port).isNull()
        assertThat(manager.controller.value!!.capabilities).contains(TvCapability.VOLUME_SET)
    }

    @Test
    fun `secondary without a factory is ignored`() = runTest {
        val manager = manager(listOf(androidTv))
        manager.select(device(secondary = listOf(TvProtocol.SONY_BRAVIA)))
        runCurrent()
        assertThat(manager.controller.value).isSameInstanceAs(androidTv.last)
    }

    @Test
    fun `no adapter at all fails without retry`() = runTest {
        val manager = manager(emptyList())
        manager.select(device())
        runCurrent()
        val state = manager.state.value as ConnectionState.Failed
        assertThat(state.willRetry).isFalse()
        assertThat(manager.controller.value).isNull()
    }

    @Test
    fun `power on sends wake-on-lan and reconnects`() = runTest {
        val factory = FakeFactory(TvProtocol.ANDROID_TV_REMOTE_V2) { repeat(2) { connectResults += TvError.Unreachable } }
        val manager = manager(listOf(factory))
        manager.select(device(mac = "AA:BB:CC:DD:EE:FF"))
        runCurrent()
        manager.powerOn()
        runCurrent()
        assertThat(wolPackets).containsExactly("255.255.255.255:9", "255.255.255.255:7", "192.168.1.255:9", "192.168.1.255:7")
        assertThat(factory.last.connectCalls).isEqualTo(2)
    }

    @Test
    fun `power on uses a MAC learned after the session was created`() = runTest {
        val factory = FakeFactory(TvProtocol.ANDROID_TV_REMOTE_V2) { repeat(2) { connectResults += TvError.Unreachable } }
        val manager = manager(listOf(factory))
        manager.select(device())
        runCurrent()
        manager.select(device(mac = "AA:BB:CC:DD:EE:FF"))
        manager.powerOn()
        runCurrent()
        assertThat(factory.created).hasSize(1)
        assertThat(wolPackets).contains("192.168.1.255:9")
    }

    @Test
    fun `power on without MAC while disconnected is unsupported`() = runTest {
        val factory = FakeFactory(TvProtocol.ANDROID_TV_REMOTE_V2) { connectResults += TvError.Unreachable }
        val manager = manager(listOf(factory))
        manager.select(device())
        runCurrent()
        val error = runCatching { manager.powerOn() }.exceptionOrNull() as TvException
        assertThat(error.error).isEqualTo(TvError.Unsupported(TvCapability.POWER_ON_OVER_NETWORK))
    }

    @Test
    fun `power on while connected uses the protocol`() = runTest {
        val manager = manager()
        manager.select(device())
        runCurrent()
        manager.powerOn()
        assertThat(androidTv.last.powerOnCalls).isEqualTo(1)
    }

    @Test
    fun `clearSelection forgets the TV`() = runTest {
        val manager = manager()
        manager.select(device())
        runCurrent()
        manager.clearSelection()
        assertThat(manager.device.value).isNull()
        assertThat(manager.controller.value).isNull()
        assertThat(manager.state.value).isEqualTo(ConnectionState.Disconnected)
        assertThat(androidTv.last.disconnectCalls).isEqualTo(1)
    }
}
