package app.remoto.protocol.skyq

import app.remoto.core.model.ConnectionState
import app.remoto.core.model.KeyAction
import app.remoto.core.model.KnownApp
import app.remoto.core.model.PairingMethod
import app.remoto.core.model.PowerState
import app.remoto.core.model.RemoteKey
import app.remoto.core.model.TvCapability
import app.remoto.core.model.TvDevice
import app.remoto.core.model.TvError
import app.remoto.core.model.TvException
import app.remoto.core.model.TvProtocol
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.fail
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes

class SkyQControllerTest {

    private val closeables = mutableListOf<AutoCloseable>()

    @After
    fun tearDown() {
        closeables.forEach { runCatching { it.close() } }
    }

    private fun fake(mode: FakeSkyQ.Mode = FakeSkyQ.Mode.NORMAL) = FakeSkyQ(mode).also { closeables += it }

    /** REST fake: answers `/as/system/information` with [info] (null = 404) and counts requests. */
    private inner class Rest(info: String?) {
        val body = AtomicReference(info)
        val hits = AtomicInteger()
        val server = MockWebServer().apply {
            dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    hits.incrementAndGet()
                    val b = body.get()
                    return when {
                        request.path == "/as/system/information" && b != null -> MockResponse().setBody(b)
                        request.path == "/as/system/deviceinformation" -> MockResponse().setBody(DEVICE_INFO)
                        else -> MockResponse().setResponseCode(404)
                    }
                }
            }
            start(InetAddress.getLoopbackAddress(), 0)
        }.also { s -> closeables += AutoCloseable { s.shutdown() } }
        val port get() = server.port
    }

    private fun closedPort(): Int = ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { it.localPort }

    private fun controller(
        remotePort: Int,
        infoPort: Int = closedPort(),
        poll: Duration = 10.minutes,
        keyTimeoutMs: Int = 3_000,
    ) = SkyQControllerFactory(Dispatchers.IO, poll, infoPort, 2_000, keyTimeoutMs).create(
        TvDevice(id = "sky", name = "Sky Q", host = "127.0.0.1", protocol = TvProtocol.SKY_Q, port = remotePort),
    ).also { c -> closeables += AutoCloseable { runBlocking { c.disconnect() } } }

    private fun hex(bytes: ByteArray) = bytes.joinToString(",") { (it.toInt() and 0xFF).toString() }

    // ---- key bytes --------------------------------------------------------------------------------------------

    @Test
    fun `handshake echoes 12 then 1 then 1 byte and sends press and release packets`() = runBlocking<Unit> {
        val box = fake()
        val tv = controller(box.port)
        tv.sendKey(RemoteKey.OK)
        val sent = box.awaitCommands(1)
        assertThat(hex(sent.single())).isEqualTo(hex(FakeSkyQ.expected(1)))
        assertThat(hex(sent.single())).isEqualTo("4,1,0,0,0,0,224,1,4,0,0,0,0,0,224,1")
        val replies = box.handshakeReplies.single()
        assertThat(String(replies[0], Charsets.US_ASCII)).isEqualTo("SKY 000.001\n")
        assertThat(replies[1].toList()).containsExactly(1.toByte())
        assertThat(replies[2].toList()).containsExactly(0.toByte())
    }

    @Test
    fun `exact bytes for power, digits, colours and high codes`() = runBlocking<Unit> {
        val box = fake()
        val tv = controller(box.port)
        val keys = listOf(
            RemoteKey.POWER to 0,
            RemoteKey.DIGIT_0 to 48, RemoteKey.DIGIT_5 to 53, RemoteKey.DIGIT_9 to 57,
            RemoteKey.RED to 32, RemoteKey.GREEN to 33, RemoteKey.YELLOW to 34, RemoteKey.BLUE to 35,
            RemoteKey.HOME to 241, RemoteKey.REWIND to 71, RemoteKey.UP to 16,
        )
        keys.forEach { (key, _) -> tv.sendKey(key) }
        tv.sendCode(SkyQCodes.BOX_OFFICE)
        val sent = box.awaitCommands(keys.size + 1)
        assertThat(sent.map(::hex)).containsExactlyElementsIn((keys.map { it.second } + 240).map { hex(FakeSkyQ.expected(it)) }).inOrder()
        // 241 → [.., 239, 1]: 224 + 15, 241 and 15
        assertThat(hex(sent[8])).isEqualTo("4,1,0,0,0,0,239,1,4,0,0,0,0,0,239,1")
        assertThat(hex(sent[2])).isEqualTo("4,1,0,0,0,0,227,5,4,0,0,0,0,0,227,5")
    }

    @Test
    fun `concurrent keys are serialized in call order`() = runBlocking<Unit> {
        val box = fake()
        val tv = controller(box.port)
        val digits = listOf(
            RemoteKey.DIGIT_1, RemoteKey.DIGIT_2, RemoteKey.DIGIT_3, RemoteKey.DIGIT_4, RemoteKey.DIGIT_5,
            RemoteKey.DIGIT_6, RemoteKey.DIGIT_7, RemoteKey.DIGIT_8,
        )
        // UNDISPATCHED-like ordering: launch in order on a single thread so each reaches the mutex in turn.
        kotlinx.coroutines.coroutineScope {
            digits.map { key -> async(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { tv.sendKey(key) } }.awaitAll()
        }
        val sent = box.awaitCommands(digits.size)
        assertThat(sent.map(::hex)).containsExactlyElementsIn(digits.map { hex(FakeSkyQ.expected(48 + it.ordinal - RemoteKey.DIGIT_0.ordinal)) }).inOrder()
    }

    @Test
    fun `DOWN sends the whole key and UP sends nothing`() = runBlocking<Unit> {
        val box = fake()
        val tv = controller(box.port)
        tv.sendKey(RemoteKey.CHANNEL_UP, KeyAction.DOWN)
        tv.sendKey(RemoteKey.CHANNEL_UP, KeyAction.UP)
        tv.sendKey(RemoteKey.CHANNEL_DOWN)
        val sent = box.awaitCommands(2)
        assertThat(sent.map(::hex)).containsExactly(hex(FakeSkyQ.expected(6)), hex(FakeSkyQ.expected(7))).inOrder()
        assertThat(box.connections - box.probes).isEqualTo(2)
    }

    @Test
    fun `PLAY_PAUSE alternates pause and play`() = runBlocking<Unit> {
        val box = fake()
        val tv = controller(box.port)
        repeat(3) { tv.sendKey(RemoteKey.PLAY_PAUSE) }
        tv.sendKey(RemoteKey.PAUSE)
        tv.sendKey(RemoteKey.PLAY_PAUSE)
        val sent = box.awaitCommands(5)
        assertThat(sent.map(::hex)).containsExactlyElementsIn(listOf(65, 64, 65, 65, 64).map { hex(FakeSkyQ.expected(it)) }).inOrder()
    }

    // ---- mapping ----------------------------------------------------------------------------------------------

    @Test
    fun `every RemoteKey is either mapped or Unsupported KEYS`() = runBlocking<Unit> {
        val unsupported = setOf(
            RemoteKey.VOLUME_UP, RemoteKey.VOLUME_DOWN, RemoteKey.MUTE, RemoteKey.NEXT, RemoteKey.PREVIOUS,
            RemoteKey.INPUT, RemoteKey.SETTINGS, RemoteKey.ASSISTANT, RemoteKey.CAPTIONS, RemoteKey.DEL,
        )
        assertThat(SkyQKeys.map.keys + unsupported).containsExactlyElementsIn(RemoteKey.entries)
        assertThat(SkyQKeys.map.keys.intersect(unsupported)).isEmpty()

        val expected = mapOf(
            RemoteKey.POWER to 0, RemoteKey.OK to 1, RemoteKey.ENTER to 1, RemoteKey.BACK to 2,
            RemoteKey.CHANNEL_UP to 6, RemoteKey.CHANNEL_DOWN to 7, RemoteKey.MENU to 10, RemoteKey.SEARCH to 10,
            RemoteKey.GUIDE to 11, RemoteKey.INFO to 14, RemoteKey.UP to 16, RemoteKey.DOWN to 17, RemoteKey.LEFT to 18,
            RemoteKey.RIGHT to 19, RemoteKey.PLAY to 64, RemoteKey.PAUSE to 65, RemoteKey.STOP to 66,
            RemoteKey.FAST_FORWARD to 69, RemoteKey.REWIND to 71, RemoteKey.HOME to 241,
        )
        expected.forEach { (key, code) -> assertThat(SkyQKeys.map[key]).isEqualTo(code) }

        val tv = controller(closedPort())
        for (key in unsupported) {
            val e = runCatching { tv.sendKey(key) }.exceptionOrNull()
            assertThat((e as TvException).error).isEqualTo(TvError.Unsupported(TvCapability.KEYS))
        }
    }

    @Test
    fun `text and app launch are unsupported and capabilities say so`() = runBlocking<Unit> {
        val tv = controller(closedPort())
        assertThat(tv.capabilities).containsExactly(TvCapability.KEYS, TvCapability.POWER_STATE)
        assertThat((runCatching { tv.sendText("ciao") }.exceptionOrNull() as TvException).error)
            .isEqualTo(TvError.Unsupported(TvCapability.TEXT_INPUT))
        assertThat((runCatching { tv.launchApp(KnownApp.NETFLIX) }.exceptionOrNull() as TvException).error)
            .isEqualTo(TvError.Unsupported(TvCapability.APP_LAUNCH))
        assertThat(tv.volume.value).isNull()
    }

    // ---- connect ----------------------------------------------------------------------------------------------

    @Test
    fun `connect succeeds on the remote port alone and power stays unknown`() = runBlocking<Unit> {
        val box = fake()
        val tv = controller(box.port)
        assertThat(tv.startPairing()).isEqualTo(PairingMethod.NONE)
        assertThat(tv.connectionState.value).isEqualTo(ConnectionState.Connected)
        assertThat(tv.powerState.value).isEqualTo(PowerState.UNKNOWN)
    }

    @Test
    fun `connect succeeds on the REST API alone and reads standby`() = runBlocking<Unit> {
        val rest = Rest(SYSTEM_INFO.replace("\"activeStandby\":false", "\"activeStandby\":true"))
        val tv = controller(closedPort(), rest.port)
        tv.connect()
        assertThat(tv.connectionState.value).isEqualTo(ConnectionState.Connected)
        assertThat(tv.powerState.value).isEqualTo(PowerState.STANDBY)
    }

    @Test
    fun `connect fails Unreachable when nothing answers`() = runBlocking<Unit> {
        val tv = controller(closedPort())
        val e = runCatching { tv.connect() }.exceptionOrNull() as TvException
        assertThat(e.error).isEqualTo(TvError.Unreachable)
        assertThat(tv.connectionState.value).isEqualTo(ConnectionState.Failed(TvError.Unreachable))
    }

    @Test
    fun `key fails Unreachable when the box refuses`() = runBlocking<Unit> {
        val tv = controller(closedPort())
        val e = runCatching { tv.sendKey(RemoteKey.OK) }.exceptionOrNull() as TvException
        assertThat(e.error).isEqualTo(TvError.Unreachable)
    }

    @Test
    fun `silent box times out within the key budget`() = runBlocking<Unit> {
        val box = fake(FakeSkyQ.Mode.SILENT)
        val tv = controller(box.port, keyTimeoutMs = 300)
        val start = System.nanoTime()
        val e = runCatching { tv.sendKey(RemoteKey.OK) }.exceptionOrNull() as TvException
        assertThat(e.error).isEqualTo(TvError.Timeout)
        assertThat((System.nanoTime() - start) / 1_000_000).isLessThan(2_000L)
    }

    @Test
    fun `box closing during handshake is a protocol error`() = runBlocking<Unit> {
        val box = fake(FakeSkyQ.Mode.CLOSE)
        val tv = controller(box.port)
        val e = runCatching { tv.sendKey(RemoteKey.OK) }.exceptionOrNull() as TvException
        assertThat(e.error).isInstanceOf(TvError.Protocol::class.java)
    }

    // ---- power ------------------------------------------------------------------------------------------------

    @Test
    fun `POWER_ON toggles only from standby, POWER_OFF only from on, POWER always`() = runBlocking<Unit> {
        val box = fake()
        val rest = Rest(SYSTEM_INFO.replace("\"activeStandby\":false", "\"activeStandby\":true"))
        val tv = controller(box.port, rest.port)
        tv.connect()
        assertThat(tv.powerState.value).isEqualTo(PowerState.STANDBY)
        tv.sendKey(RemoteKey.POWER_OFF) // already in standby: nothing sent
        tv.sendKey(RemoteKey.POWER_ON) // toggles
        assertThat(tv.powerState.value).isEqualTo(PowerState.ON)
        tv.sendKey(RemoteKey.POWER_ON) // already on: nothing sent
        tv.sendKey(RemoteKey.POWER) // always toggles
        assertThat(tv.powerState.value).isEqualTo(PowerState.STANDBY)
        tv.powerOn()
        val sent = box.awaitCommands(3)
        assertThat(sent.map(::hex)).containsExactly(hex(FakeSkyQ.expected(0)), hex(FakeSkyQ.expected(0)), hex(FakeSkyQ.expected(0)))
        Thread.sleep(100)
        assertThat(box.commands).hasSize(3)
    }

    @Test
    fun `polling refreshes power and stops on disconnect`() = runBlocking<Unit> {
        val box = fake()
        val rest = Rest(SYSTEM_INFO)
        val tv = controller(box.port, rest.port, poll = 50.milliseconds)
        tv.connect()
        assertThat(tv.powerState.value).isEqualTo(PowerState.ON)
        rest.body.set(SYSTEM_INFO.replace("\"activeStandby\":false", "\"activeStandby\":true"))
        val end = System.currentTimeMillis() + 5_000
        while (tv.powerState.value != PowerState.STANDBY && System.currentTimeMillis() < end) Thread.sleep(10)
        assertThat(tv.powerState.value).isEqualTo(PowerState.STANDBY)

        tv.disconnect()
        Thread.sleep(100)
        val after = rest.hits.get()
        Thread.sleep(300)
        assertThat(rest.hits.get()).isEqualTo(after)
        assertThat(tv.connectionState.value).isEqualTo(ConnectionState.Disconnected)
    }

    @Test
    fun `polling moves to Failed when both REST and remote port disappear`() = runBlocking<Unit> {
        val box = fake()
        val rest = Rest(SYSTEM_INFO)
        val tv = controller(box.port, rest.port, poll = 30.milliseconds)
        tv.connect()
        rest.body.set(null)
        box.close()
        val end = System.currentTimeMillis() + 5_000
        while (tv.connectionState.value == ConnectionState.Connected && System.currentTimeMillis() < end) Thread.sleep(10)
        assertThat(tv.connectionState.value).isEqualTo(ConnectionState.Failed(TvError.Unreachable))
        assertThat(tv.powerState.value).isEqualTo(PowerState.UNKNOWN)
    }

    // ---- device info / MAC --------------------------------------------------------------------------------------

    @Test
    fun `parses system information`() {
        val info = SkyQSystemInfo.parse(SYSTEM_INFO)
        assertThat(info.activeStandby).isFalse()
        assertThat(info.powerState).isEqualTo(PowerState.ON)
        assertThat(info.deviceType).isEqualTo("GATEWAYSTB")
        assertThat(info.modelNumber).isEqualTo("Q200")
        assertThat(info.hardwareModel).isEqualTo("ES240")
        assertThat(info.hardwareName).isEqualTo("Falcon")
        assertThat(info.manufacturer).isEqualTo("Sky")
        assertThat(info.serialNumber).isEqualTo("0D1234567890")
        assertThat(info.ipAddress).isEqualTo("192.168.1.60")
        assertThat(info.macAddress).isEqualTo("7C:1A:2B:3C:4D:5E")
    }

    @Test
    fun `power mapping and lenient fields`() {
        assertThat(SkyQSystemInfo.parse("""{"activeStandby":true}""").powerState).isEqualTo(PowerState.STANDBY)
        assertThat(SkyQSystemInfo.parse("""{"activeStandby":"false"}""").powerState).isEqualTo(PowerState.ON)
        assertThat(SkyQSystemInfo.parse("""{"deviceType":"MULTIROOMSTB"}""").powerState).isEqualTo(PowerState.UNKNOWN)
        val bad = runCatching { SkyQSystemInfo.parse("<html>nope</html>") }.exceptionOrNull() as TvException
        assertThat(bad.error).isInstanceOf(TvError.Protocol::class.java)
        val array = runCatching { SkyQSystemInfo.parse("[1,2]") }.exceptionOrNull() as TvException
        assertThat(array.error).isInstanceOf(TvError.Protocol::class.java)
    }

    @Test
    fun `MAC normalization`() {
        assertThat(SkyQSystemInfo.normalizeMac("7c:1a:2b:3c:4d:5e")).isEqualTo("7C:1A:2B:3C:4D:5E")
        assertThat(SkyQSystemInfo.normalizeMac("7C-1A-2B-3C-4D-5E")).isEqualTo("7C:1A:2B:3C:4D:5E")
        assertThat(SkyQSystemInfo.normalizeMac("7c1a2b3c4d5e")).isEqualTo("7C:1A:2B:3C:4D:5E")
        assertThat(SkyQSystemInfo.normalizeMac("00:00:00:00:00:00")).isNull()
        assertThat(SkyQSystemInfo.normalizeMac("zz:1a:2b:3c:4d:5e")).isNull()
        assertThat(SkyQSystemInfo.normalizeMac(null)).isNull()
    }

    @Test
    fun `fetchMacAddress reads information then falls back to deviceinformation`() = runBlocking<Unit> {
        val rest = Rest(SYSTEM_INFO)
        val tv = controller(closedPort(), rest.port)
        assertThat(tv.fetchMacAddress()).isEqualTo("7C:1A:2B:3C:4D:5E")

        val restNoMac = Rest("""{"activeStandby":false,"deviceType":"GATEWAYSTB"}""")
        val tv2 = controller(closedPort(), restNoMac.port)
        assertThat(tv2.fetchMacAddress()).isEqualTo("AA:BB:CC:00:11:22")
    }

    @Test
    fun `fetchMacAddress throws when the REST API is unreachable`() = runBlocking<Unit> {
        val tv = controller(closedPort())
        try {
            tv.fetchMacAddress()
            fail("expected TvException")
        } catch (e: TvException) {
            assertThat(e.error).isEqualTo(TvError.Unreachable)
        }
    }

    @Test
    fun `packet rejects out of range codes`() {
        assertThat(runCatching { SkyQKeys.packet(256, true) }.isFailure).isTrue()
        assertThat(SkyQKeys.packet(255, false).map { it.toInt() and 0xFF }).containsExactly(4, 0, 0, 0, 0, 0, 239, 15).inOrder()
    }

    @Test
    fun `factory exposes SKY_Q and default port`() {
        assertThat(SkyQControllerFactory().protocol).isEqualTo(TvProtocol.SKY_Q)
        assertThat(SkyQController.DEFAULT_PORT).isEqualTo(49160)
    }

    companion object {
        /** Representative `/as/system/information` answer of a Sky Q 2 TB box (values anonymised). */
        val SYSTEM_INFO = """
            {"activeStandby":false,"bouquet":4101,"deviceType":"GATEWAYSTB","gatewayIPAddress":"192.168.1.1",
             "hardwareModel":"ES240","hardwareName":"Falcon","manufacturer":"Sky","modelNumber":"Q200",
             "serialNumber":"0D1234567890","IPAddress":"192.168.1.60","MACAddress":"7c:1a:2b:3c:4d:5e",
             "wakeReason":"user","systemUptime":123456,"hdrCapable":true,"uhdCapable":true}
        """.trimIndent()

        const val DEVICE_INFO = """{"ASVersion":"Q1.2","IPAddress":"192.168.1.60","MACAddress":"AA:BB:CC:00:11:22","modelNumber":"Q200"}"""
    }
}
