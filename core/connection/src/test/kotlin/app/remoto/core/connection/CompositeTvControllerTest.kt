package app.remoto.core.connection

import app.remoto.core.model.ConnectionState
import app.remoto.core.model.KnownApp
import app.remoto.core.model.PowerState
import app.remoto.core.model.RemoteKey
import app.remoto.core.model.TvCapability
import app.remoto.core.model.TvError
import app.remoto.core.model.TvException
import app.remoto.core.model.TvProtocol
import app.remoto.core.model.VolumeState
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

class CompositeTvControllerTest {

    private val primary = FakeTvController(
        device(TvProtocol.ANDROID_TV_REMOTE_V2),
        setOf(TvCapability.KEYS, TvCapability.TEXT_INPUT, TvCapability.APP_LAUNCH),
    )
    private val bravia = FakeTvController(
        device(TvProtocol.SONY_BRAVIA),
        setOf(TvCapability.KEYS, TvCapability.VOLUME_SET, TvCapability.VOLUME_STATE, TvCapability.POWER_STATE),
    )

    private fun TestScope.composite() = CompositeTvController(primary, listOf(bravia), backgroundScope)

    @Test
    fun `connects both and unions capabilities`() = runTest {
        val tv = composite()
        tv.connect()
        assertThat(tv.connectionState.value).isEqualTo(ConnectionState.Connected)
        assertThat(tv.capabilities).containsExactly(
            TvCapability.KEYS, TvCapability.TEXT_INPUT, TvCapability.APP_LAUNCH,
            TvCapability.VOLUME_SET, TvCapability.VOLUME_STATE, TvCapability.POWER_STATE,
        )
    }

    @Test
    fun `secondary failure does not break the primary`() = runTest {
        bravia.connectResults += TvError.PairingRequired
        val tv = composite()
        tv.connect()
        assertThat(tv.connectionState.value).isEqualTo(ConnectionState.Connected)
        assertThat(tv.capabilities).containsExactly(TvCapability.KEYS, TvCapability.TEXT_INPUT, TvCapability.APP_LAUNCH)
        tv.sendKey(RemoteKey.HOME)
        assertThat(primary.keys).containsExactly(RemoteKey.HOME)
    }

    @Test
    fun `hanging secondary is abandoned after its timeout`() = runTest {
        bravia.connectDelay = { awaitCancellation() }
        val tv = CompositeTvController(primary, listOf(bravia), backgroundScope, secondaryConnectTimeoutMs = 2_000)
        tv.connect()
        assertThat(testScheduler.currentTime).isEqualTo(2_000)
        assertThat(tv.connectionState.value).isEqualTo(ConnectionState.Connected)
    }

    @Test
    fun `primary failure propagates`() = runTest {
        primary.connectResults += TvError.Unreachable
        val error = runCatching { composite().connect() }.exceptionOrNull()
        assertThat((error as TvException).error).isEqualTo(TvError.Unreachable)
    }

    @Test
    fun `operations go to the first controller with the capability`() = runTest {
        val tv = composite()
        tv.connect()
        tv.sendKey(RemoteKey.OK)
        tv.sendText("hello")
        tv.launchApp(KnownApp.NETFLIX)
        tv.setVolume(12)
        assertThat(primary.keys).containsExactly(RemoteKey.OK)
        assertThat(bravia.keys).isEmpty()
        assertThat(primary.texts).containsExactly("hello")
        assertThat(primary.apps).containsExactly(KnownApp.NETFLIX)
        assertThat(bravia.volumeSets).containsExactly(12)
    }

    @Test
    fun `falls back to the next capable controller when one throws`() = runTest {
        val tv = composite()
        tv.connect()
        primary.commandError = TvError.Timeout
        tv.sendKey(RemoteKey.MUTE)
        assertThat(bravia.keys).containsExactly(RemoteKey.MUTE)
    }

    @Test
    fun `missing capability is unsupported`() = runTest {
        primary.connect()
        val tv = CompositeTvController(primary, emptyList(), backgroundScope)
        val error = runCatching { tv.setVolume(3) }.exceptionOrNull() as TvException
        assertThat(error.error).isEqualTo(TvError.Unsupported(TvCapability.VOLUME_SET))
    }

    @Test
    fun `nothing connected is unreachable`() = runTest {
        val error = runCatching { composite().sendKey(RemoteKey.OK) }.exceptionOrNull() as TvException
        assertThat(error.error).isEqualTo(TvError.Unreachable)
    }

    @Test
    fun `volume and power state come from the connected provider`() = runTest {
        val tv = composite()
        tv.connect()
        bravia.volume.value = VolumeState(10, 100, muted = false)
        bravia.powerState.value = PowerState.ON
        runCurrent()
        assertThat(tv.volume.value).isEqualTo(VolumeState(10, 100, muted = false))
        assertThat(tv.powerState.value).isEqualTo(PowerState.ON)

        bravia.drop()
        runCurrent()
        assertThat(tv.volume.value).isNull()
        assertThat(tv.powerState.value).isEqualTo(PowerState.UNKNOWN)
    }

    @Test
    fun `pairing goes to the primary and then connects secondaries`() = runTest {
        primary.connectResults += TvError.PairingRequired
        val tv = composite()
        runCatching { tv.connect() }
        tv.startPairing()
        tv.finishPairing("1234")
        assertThat(tv.connectionState.value).isEqualTo(ConnectionState.Connected)
        assertThat(bravia.connectionState.value).isEqualTo(ConnectionState.Connected)
    }

    @Test
    fun `disconnect closes all even if a secondary throws`() = runTest {
        val tv = composite()
        tv.connect()
        val throwing = object : app.remoto.core.model.TvController by bravia {
            override suspend fun disconnect() = throw TvException(TvError.Timeout)
        }
        val tv2 = CompositeTvController(primary, listOf(throwing), backgroundScope)
        tv2.disconnect()
        assertThat(primary.disconnectCalls).isEqualTo(1)
        tv.disconnect()
        assertThat(bravia.disconnectCalls).isEqualTo(1)
    }

    @Test
    fun `power on prefers a controller that can do it over the network`() = runTest {
        val networkPower = FakeTvController(device(TvProtocol.SONY_BRAVIA), setOf(TvCapability.POWER_ON_OVER_NETWORK))
        val tv = CompositeTvController(primary, listOf(networkPower), backgroundScope)
        tv.connect()
        tv.powerOn()
        assertThat(networkPower.powerOnCalls).isEqualTo(1)
        assertThat(primary.powerOnCalls).isEqualTo(0)
    }

    @Test
    fun `controllers exposes primary first then secondaries`() = runTest {
        assertThat(composite().controllers).containsExactly(primary, bravia).inOrder()
    }

    @Test
    fun `pointer is unsupported when no part has it, delegated when one does`() = runTest {
        val tv = composite()
        tv.connect()
        val error = runCatching { tv.movePointer(3, 4) }.exceptionOrNull() as TvException
        assertThat(error.error).isEqualTo(TvError.Unsupported(TvCapability.POINTER))

        val pointerTv = FakeTvController(device(TvProtocol.LG_WEBOS), setOf(TvCapability.KEYS, TvCapability.POINTER))
        val withPointer = CompositeTvController(primary, listOf(pointerTv), backgroundScope)
        withPointer.connect()
        withPointer.movePointer(3, 4)
        withPointer.scroll(0, -2)
        withPointer.pointerClick()
        assertThat(pointerTv.pointer).containsExactly("move 3 4", "scroll 0 -2", "click").inOrder()
    }
}
