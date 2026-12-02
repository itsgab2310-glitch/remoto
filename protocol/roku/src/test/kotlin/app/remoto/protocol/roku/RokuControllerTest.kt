package app.remoto.protocol.roku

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
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class)
class RokuControllerTest {

    private val server = MockWebServer()
    private val roku = FakeRoku()

    @Before
    fun setUp() {
        server.dispatcher = roku
        server.start(InetAddress.getByName("127.0.0.1"), 0)
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun device(port: Int = server.port) =
        TvDevice(id = "roku-1", name = "Roku", host = "127.0.0.1", protocol = TvProtocol.ROKU_ECP, port = port)

    private fun TestScope.controller(port: Int = server.port): RokuController =
        RokuControllerFactory(StandardTestDispatcher(testScheduler), 10.seconds).create(device(port))

    private suspend inline fun expectError(expected: TvError, block: () -> Unit) {
        try {
            block()
            fail("Expected $expected")
        } catch (e: TvException) {
            assertThat(e.error).isEqualTo(expected)
        }
    }

    private fun freePort(): Int = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { it.localPort }

    // ---- factory / connect -------------------------------------------------------------------

    @Test
    fun `factory exposes protocol, default port and capabilities`() = runTest {
        val factory = RokuControllerFactory()
        assertThat(factory.protocol).isEqualTo(TvProtocol.ROKU_ECP)
        assertThat(RokuController.DEFAULT_PORT).isEqualTo(8060)
        val c = factory.create(device())
        assertThat(c.capabilities).containsExactly(
            TvCapability.KEYS, TvCapability.TEXT_INPUT, TvCapability.APP_LAUNCH, TvCapability.POWER_STATE,
        )
        assertThat(c.volume.value).isNull()
        assertThat(roku.calls).isEmpty() // no IO before connect
    }

    @Test
    fun `connect reads device-info and moves to Connected`() = runTest {
        val c = controller()
        c.connect()
        assertThat(c.connectionState.value).isEqualTo(ConnectionState.Connected)
        assertThat(c.powerState.value).isEqualTo(PowerState.ON)
        assertThat(roku.paths).containsExactly("/query/device-info")
        assertThat(roku.calls.single().method).isEqualTo("GET")
        c.disconnect()
        assertThat(c.connectionState.value).isEqualTo(ConnectionState.Disconnected)
    }

    @Test
    fun `connect refused maps to Unreachable`() = runTest {
        val c = controller(port = freePort())
        expectError(TvError.Unreachable) { c.connect() }
        assertThat(c.connectionState.value).isEqualTo(ConnectionState.Failed(TvError.Unreachable))
    }

    @Test
    fun `connect with malformed device-info fails with Protocol`() = runTest {
        roku.deviceInfo = "<html>nope</html>"
        val c = controller()
        try {
            c.connect()
            fail()
        } catch (e: TvException) {
            assertThat(e.error).isInstanceOf(TvError.Protocol::class.java)
        }
        assertThat(c.connectionState.value).isInstanceOf(ConnectionState.Failed::class.java)
    }

    @Test
    fun `pairing is NONE and connects`() = runTest {
        val c = controller()
        assertThat(c.startPairing()).isEqualTo(PairingMethod.NONE)
        assertThat(c.connectionState.value).isEqualTo(ConnectionState.Connected)
        c.disconnect()
        c.finishPairing("ignored")
        assertThat(c.connectionState.value).isEqualTo(ConnectionState.Connected)
        c.disconnect()
    }

    // ---- device-info -------------------------------------------------------------------------

    @Test
    fun `device-info of a Roku TV`() {
        val info = RokuXml.parseDeviceInfo(FakeRoku.ROKU_TV_DEVICE_INFO)
        assertThat(info).isEqualTo(
            RokuDeviceInfo(
                friendlyName = "TV Soggiorno",
                modelName = "55S425",
                vendorName = "TCL",
                isTv = true,
                supportsWakeOnWlan = true,
                networkType = "wifi",
                wifiMac = "D8:31:34:AA:BB:CC",
                ethernetMac = "D8:31:34:AA:BB:CD",
                powerMode = "PowerOn",
            ),
        )
        assertThat(info.powerState).isEqualTo(PowerState.ON)
        assertThat(info.macAddress).isEqualTo("D8:31:34:AA:BB:CC") // wifi is the active interface
    }

    @Test
    fun `device-info of a stick`() {
        val info = RokuXml.parseDeviceInfo(FakeRoku.STICK_DEVICE_INFO)
        assertThat(info.isTv).isFalse()
        assertThat(info.supportsWakeOnWlan).isFalse()
        assertThat(info.friendlyName).isEqualTo("Camera")
        assertThat(info.modelName).isEqualTo("Roku Streaming Stick 4K")
        assertThat(info.wifiMac).isNull()
        assertThat(info.macAddress).isEqualTo("AC:3A:7A:01:02:03")
        assertThat(info.powerState).isEqualTo(PowerState.STANDBY)
    }

    @Test
    fun `power-mode mapping`() {
        assertThat(powerStateOf("PowerOn")).isEqualTo(PowerState.ON)
        assertThat(powerStateOf("DisplayOff")).isEqualTo(PowerState.STANDBY)
        assertThat(powerStateOf("Ready")).isEqualTo(PowerState.STANDBY)
        assertThat(powerStateOf("Headless")).isEqualTo(PowerState.STANDBY)
        assertThat(powerStateOf("Whatever")).isEqualTo(PowerState.UNKNOWN)
        assertThat(powerStateOf(null)).isEqualTo(PowerState.UNKNOWN)
    }

    @Test
    fun `MAC extraction prefers the active interface and normalizes`() = runTest {
        val c = controller()
        assertThat(c.fetchMacAddress()).isEqualTo("D8:31:34:AA:BB:CC")
        roku.deviceInfo = FakeRoku.ROKU_TV_DEVICE_INFO.replace("<network-type>wifi", "<network-type>ethernet")
        assertThat(c.fetchDeviceInfo().macAddress).isEqualTo("D8:31:34:AA:BB:CD")
        assertThat(normalizeMac("not-a-mac")).isNull()
        assertThat(normalizeMac("00:00:00:00:00:00")).isNull()
        assertThat(normalizeMac("aabbccddeeff")).isEqualTo("AA:BB:CC:DD:EE:FF")
    }

    @Test
    fun `XXE payload is rejected without reading the file`() {
        val secret = kotlin.io.path.createTempFile("roku-xxe", ".txt").toFile().apply { writeText("TOP-SECRET") }
        try {
            val payload = """
                <?xml version="1.0"?>
                <!DOCTYPE device-info [<!ENTITY xxe SYSTEM "${secret.toURI()}">]>
                <device-info><friendly-device-name>&xxe;</friendly-device-name></device-info>
            """.trimIndent()
            try {
                RokuXml.parseDeviceInfo(payload)
                fail("XXE accepted")
            } catch (e: TvException) {
                assertThat(e.error).isInstanceOf(TvError.Protocol::class.java)
                assertThat(e.message.orEmpty()).doesNotContain("TOP-SECRET")
            }
            val billionLaughs = """<!doctype apps [<!entity a "aaaa">]><apps><app id="1">&a;</app></apps>"""
            try {
                RokuXml.parseApps(billionLaughs)
                fail("DOCTYPE accepted")
            } catch (e: TvException) {
                assertThat(e.error).isInstanceOf(TvError.Protocol::class.java)
            }
        } finally {
            secret.delete()
        }
    }

    @Test
    fun `XXE served by the device fails connect`() = runTest {
        roku.deviceInfo = """<!DOCTYPE x [<!ENTITY e SYSTEM "file:///etc/passwd">]><device-info><power-mode>&e;</power-mode></device-info>"""
        val c = controller()
        try {
            c.connect()
            fail()
        } catch (e: TvException) {
            assertThat(e.error).isInstanceOf(TvError.Protocol::class.java)
        }
    }

    // ---- keys --------------------------------------------------------------------------------

    private val expectedKeys = mapOf(
        RemoteKey.POWER to "Power", RemoteKey.POWER_ON to "PowerOn", RemoteKey.POWER_OFF to "PowerOff",
        RemoteKey.UP to "Up", RemoteKey.DOWN to "Down", RemoteKey.LEFT to "Left", RemoteKey.RIGHT to "Right",
        RemoteKey.OK to "Select", RemoteKey.BACK to "Back", RemoteKey.HOME to "Home", RemoteKey.MENU to "Info",
        RemoteKey.INFO to "Info", RemoteKey.PLAY to "Play", RemoteKey.PAUSE to "Play", RemoteKey.PLAY_PAUSE to "Play",
        RemoteKey.FAST_FORWARD to "Fwd", RemoteKey.REWIND to "Rev", RemoteKey.PREVIOUS to "InstantReplay",
        RemoteKey.VOLUME_UP to "VolumeUp", RemoteKey.VOLUME_DOWN to "VolumeDown", RemoteKey.MUTE to "VolumeMute",
        RemoteKey.CHANNEL_UP to "ChannelUp", RemoteKey.CHANNEL_DOWN to "ChannelDown", RemoteKey.SEARCH to "Search",
        RemoteKey.DEL to "Backspace", RemoteKey.ENTER to "Enter",
        RemoteKey.DIGIT_0 to "Lit_0", RemoteKey.DIGIT_1 to "Lit_1", RemoteKey.DIGIT_2 to "Lit_2",
        RemoteKey.DIGIT_3 to "Lit_3", RemoteKey.DIGIT_4 to "Lit_4", RemoteKey.DIGIT_5 to "Lit_5",
        RemoteKey.DIGIT_6 to "Lit_6", RemoteKey.DIGIT_7 to "Lit_7", RemoteKey.DIGIT_8 to "Lit_8",
        RemoteKey.DIGIT_9 to "Lit_9",
    )

    private val unsupportedKeys = setOf(
        RemoteKey.STOP, RemoteKey.NEXT, RemoteKey.INPUT, RemoteKey.GUIDE, RemoteKey.SETTINGS, RemoteKey.ASSISTANT,
        RemoteKey.CAPTIONS, RemoteKey.RED, RemoteKey.GREEN, RemoteKey.YELLOW, RemoteKey.BLUE,
    )

    @Test
    fun `every RemoteKey is either mapped or explicitly unsupported`() {
        assertThat(expectedKeys.keys + unsupportedKeys).containsExactlyElementsIn(RemoteKey.entries)
        assertThat(RokuKeys.map).isEqualTo(expectedKeys)
    }

    @Test
    fun `keypress keydown keyup paths for all mapped keys, in order`() = runTest {
        val c = controller()
        val expected = mutableListOf<String>()
        for ((key, name) in expectedKeys) {
            c.sendKey(key)
            c.sendKey(key, KeyAction.DOWN)
            c.sendKey(key, KeyAction.UP)
            expected += listOf("/keypress/$name", "/keydown/$name", "/keyup/$name")
        }
        assertThat(roku.postPaths()).containsExactlyElementsIn(expected).inOrder()
        assertThat(roku.calls.all { it.bodySize == 0L }).isTrue()
    }

    @Test
    fun `unsupported keys throw Unsupported KEYS without IO`() = runTest {
        val c = controller()
        for (key in unsupportedKeys) {
            expectError(TvError.Unsupported(TvCapability.KEYS)) { c.sendKey(key) }
        }
        assertThat(roku.calls).isEmpty()
    }

    @Test
    fun `power keys update power state and powerOn sends PowerOn`() = runTest {
        val c = controller()
        c.sendKey(RemoteKey.POWER_OFF)
        assertThat(c.powerState.value).isEqualTo(PowerState.STANDBY)
        c.powerOn()
        assertThat(c.powerState.value).isEqualTo(PowerState.ON)
        assertThat(roku.postPaths()).containsExactly("/keypress/PowerOff", "/keypress/PowerOn").inOrder()
    }

    @Test
    fun `limited mode 403 maps to Protocol ecp_limited`() = runTest {
        roku.limitedMode = true
        val c = controller()
        expectError(TvError.Protocol(ECP_LIMITED)) { c.sendKey(RemoteKey.HOME) }
        expectError(TvError.Protocol(ECP_LIMITED)) { c.sendText("a") }
        expectError(TvError.Protocol(ECP_LIMITED)) { c.launchApp(KnownApp.NETFLIX) }
        roku.deviceInfoResponse = { MockResponse().setResponseCode(403).setBody("limited mode") }
        expectError(TvError.Protocol(ECP_LIMITED)) { c.connect() }
        assertThat(c.connectionState.value).isEqualTo(ConnectionState.Failed(TvError.Protocol(ECP_LIMITED)))
    }

    @Test
    fun `other HTTP errors map to Protocol`() = runTest {
        roku.deviceInfoResponse = { MockResponse().setResponseCode(500) }
        val c = controller()
        try {
            c.connect()
            fail()
        } catch (e: TvException) {
            assertThat(e.error).isInstanceOf(TvError.Protocol::class.java)
            assertThat(e.error).isNotEqualTo(TvError.Protocol(ECP_LIMITED))
        }
    }

    // ---- text --------------------------------------------------------------------------------

    @Test
    fun `text is sent as Lit_ keypresses, URL-encoded UTF-8, in order`() = runTest {
        val c = controller()
        c.sendText("Ab 1&/è+😀?%")
        assertThat(roku.postPaths()).containsExactly(
            "/keypress/Lit_A",
            "/keypress/Lit_b",
            "/keypress/Lit_%20",
            "/keypress/Lit_1",
            "/keypress/Lit_%26",
            "/keypress/Lit_%2F",
            "/keypress/Lit_%C3%A8",
            "/keypress/Lit_%2B",
            "/keypress/Lit_%F0%9F%98%80",
            "/keypress/Lit_%3F",
            "/keypress/Lit_%25",
        ).inOrder()
    }

    @Test
    fun `empty text sends nothing`() = runTest {
        controller().sendText("")
        assertThat(roku.calls).isEmpty()
    }

    @Test
    fun `literal encoding helper`() {
        assertThat(RokuKeys.literal(' '.code)).isEqualTo("Lit_%20")
        assertThat(RokuKeys.literal('*'.code)).isEqualTo("Lit_%2A")
        assertThat(RokuKeys.literals("é").single()).isEqualTo("Lit_%C3%A9")
        assertThat(RokuKeys.literals("👍🏽")).containsExactly("Lit_%F0%9F%91%8D", "Lit_%F0%9F%8F%BD").inOrder()
    }

    // ---- apps --------------------------------------------------------------------------------

    @Test
    fun `app list parsing`() = runTest {
        val apps = controller().installedApps()
        assertThat(apps.map { it.id }).containsExactly("tvinput.hdmi1", "12", "837", "291097", "55555", "31012").inOrder()
        assertThat(apps[1]).isEqualTo(RokuApp("12", "Netflix", "appl"))
        assertThat(apps.last().name).isEqualTo("Movies & TV")
        assertThat(apps.first().type).isEqualTo("tvin")
    }

    @Test
    fun `launch by well-known id and title fallback`() = runTest {
        val c = controller()
        c.launchApp(KnownApp.NETFLIX)
        c.launchApp(KnownApp.YOUTUBE)
        c.launchApp(KnownApp.DISNEY_PLUS)
        c.launchApp(KnownApp.RAIPLAY) // no well-known id: matched by title
        assertThat(roku.postPaths()).containsExactly(
            "/launch/12", "/launch/837", "/launch/291097", "/launch/55555",
        ).inOrder()
        assertThat(roku.paths.count { it == "/query/apps" }).isEqualTo(1) // cached
    }

    @Test
    fun `title fallback matches a renamed channel when the well-known id differs`() = runTest {
        roku.appsXml = """<apps><app id="999" type="appl">Disney+</app><app id="77" type="appl">Spotify Music</app></apps>"""
        val c = controller()
        c.launchApp(KnownApp.DISNEY_PLUS)
        c.launchApp(KnownApp.SPOTIFY)
        assertThat(roku.postPaths()).containsExactly("/launch/999", "/launch/77").inOrder()
    }

    @Test
    fun `missing channel refreshes the list once then fails`() = runTest {
        val c = controller()
        try {
            c.launchApp(KnownApp.PRIME_VIDEO)
            fail()
        } catch (e: TvException) {
            assertThat(e.error).isInstanceOf(TvError.Protocol::class.java)
        }
        assertThat(roku.paths.count { it == "/query/apps" }).isEqualTo(2)
        assertThat(roku.postPaths()).isEmpty()
    }

    @Test
    fun `unreadable app list launches the well-known id blindly`() = runTest {
        roku.appsXml = "garbage"
        val c = controller()
        c.launchApp(KnownApp.SPOTIFY)
        assertThat(roku.postPaths()).containsExactly("/launch/22297")
    }

    @Test
    fun `launchChannel passes contentId and mediaType`() = runTest {
        controller().launchChannel("12", contentId = "80057281", mediaType = "movie")
        assertThat(roku.postPaths()).containsExactly("/launch/12?contentId=80057281&mediaType=movie")
    }

    // ---- polling -----------------------------------------------------------------------------

    @Test
    fun `polling refreshes power every interval and stops on disconnect`() = runTest {
        val c = controller()
        c.connect()
        runCurrent()
        assertThat(roku.deviceInfoCalls()).isEqualTo(1)

        advanceTimeBy(9.seconds)
        runCurrent()
        assertThat(roku.deviceInfoCalls()).isEqualTo(1) // not before the interval

        roku.deviceInfo = FakeRoku.ROKU_TV_DEVICE_INFO.replace("PowerOn", "DisplayOff")
        advanceTimeBy(1.seconds)
        runCurrent()
        assertThat(roku.deviceInfoCalls()).isEqualTo(2)
        assertThat(c.powerState.value).isEqualTo(PowerState.STANDBY)

        advanceTimeBy(20.seconds)
        runCurrent()
        assertThat(roku.deviceInfoCalls()).isEqualTo(4)

        c.disconnect()
        advanceTimeBy(60.seconds)
        runCurrent()
        assertThat(roku.deviceInfoCalls()).isEqualTo(4)
    }

    @Test
    fun `polling marks the connection failed after repeated errors`() = runTest {
        val c = controller()
        c.connect()
        runCurrent()
        server.shutdown()
        repeat(RokuController.MAX_POLL_FAILURES) {
            advanceTimeBy(10.seconds)
            runCurrent()
        }
        assertThat(c.connectionState.value).isEqualTo(ConnectionState.Failed(TvError.Unreachable))
        assertThat(c.powerState.value).isEqualTo(PowerState.UNKNOWN)
    }
}
