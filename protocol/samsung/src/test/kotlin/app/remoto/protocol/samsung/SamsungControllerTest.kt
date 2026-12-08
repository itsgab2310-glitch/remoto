package app.remoto.protocol.samsung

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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockWebServer
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.After
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket
import java.util.Base64
import java.util.concurrent.TimeUnit
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

class SamsungControllerTest {

    private val tv = FakeSamsungTv()
    private val store = InMemoryCredentialStore()
    private val scope = "samsung:tv-1"
    private val certificate = newCertificate()
    private val secure = httpsServer(certificate)
    private val plain = MockWebServer()
    private val extraServers = mutableListOf<MockWebServer>()
    private val controllers = mutableListOf<SamsungController>()
    private val client = OkHttpClient.Builder()
        .connectTimeout(2, TimeUnit.SECONDS)
        .readTimeout(2, TimeUnit.SECONDS)
        .writeTimeout(2, TimeUnit.SECONDS)
        .build()

    @Before
    fun setUp() {
        secure.dispatcher = tv
        secure.start(InetAddress.getByName("127.0.0.1"), 0)
        plain.dispatcher = tv
        plain.start(InetAddress.getByName("127.0.0.1"), 0)
    }

    @After
    fun tearDown() = runBlocking {
        controllers.forEach { it.disconnect() }
        (extraServers + secure + plain).forEach { runCatching { it.shutdown() } }
        Unit
    }

    // ---- helpers ---------------------------------------------------------------------------------

    private fun newCertificate(): HeldCertificate = HeldCertificate.Builder()
        .commonName("Samsung TV")
        .addSubjectAlternativeName("127.0.0.1")
        .build()

    private fun httpsServer(cert: HeldCertificate) = MockWebServer().apply {
        useHttps(HandshakeCertificates.Builder().heldCertificate(cert).build().sslSocketFactory(), false)
    }

    private fun config(
        legacyPort: Int = plain.port,
        pairingTimeout: Duration = 5.seconds,
        authTimeout: Duration = 1.seconds,
        pollInterval: Duration = 10.seconds,
    ) = SamsungConfig(
        legacyPort = legacyPort,
        authTimeout = authTimeout,
        pairingTimeout = pairingTimeout,
        promptGrace = 150.milliseconds,
        pollInterval = pollInterval,
        powerRefreshDelay = 50.milliseconds,
        appListTimeout = 500.milliseconds,
        clock = { 1_700_000_000_123L },
    )

    private fun controller(port: Int? = secure.port, config: SamsungConfig = config()): SamsungController {
        val device = TvDevice(id = "tv-1", name = "Samsung", host = "127.0.0.1", protocol = TvProtocol.SAMSUNG_TIZEN, port = port)
        return SamsungControllerFactory(store, client, Dispatchers.IO, config).create(device).also { controllers += it }
    }

    private fun closedPort(): Int = ServerSocket(0).use { it.localPort }

    private suspend fun stored(key: String): String? = store.get(scope, key)?.decodeToString()

    private suspend fun pair(controller: SamsungController) {
        controller.startPairing()
        controller.finishPairing("")
        assertThat(controller.connectionState.value).isEqualTo(ConnectionState.Connected)
    }

    /** A controller paired and connected over wss, with the TV's prompt then switched to [after]. */
    private suspend fun connected(after: FakeSamsungTv.Prompt = FakeSamsungTv.Prompt.IGNORE): SamsungController {
        tv.prompt = FakeSamsungTv.Prompt.ACCEPT_NOW
        val controller = controller()
        pair(controller)
        tv.prompt = after
        return controller
    }

    private suspend inline fun expectError(expected: TvError, block: () -> Unit) {
        try {
            block()
            fail("Expected $expected")
        } catch (e: TvException) {
            assertThat(e.error).isEqualTo(expected)
        }
    }

    private suspend fun eventually(timeout: Duration = 3.seconds, condition: () -> Boolean) {
        withTimeout(timeout) { while (!condition()) delay(20) }
    }

    private suspend fun SamsungController.awaitState(state: ConnectionState) =
        withTimeout(5.seconds) { connectionState.first { it == state } }

    private fun test(block: suspend CoroutineScope.() -> Unit) = runBlocking { block() }

    // ---- factory ----------------------------------------------------------------------------------

    @Test
    fun `factory exposes protocol, port and capabilities`() {
        val factory = SamsungControllerFactory(store)
        assertThat(factory.protocol).isEqualTo(TvProtocol.SAMSUNG_TIZEN)
        assertThat(SamsungController.DEFAULT_PORT).isEqualTo(8002)
        val controller = factory.create(TvDevice("x", "TV", "10.0.0.2", TvProtocol.SAMSUNG_TIZEN))
        assertThat(controller.capabilities).containsExactly(
            TvCapability.KEYS, TvCapability.TEXT_INPUT, TvCapability.APP_LAUNCH, TvCapability.POWER_STATE, TvCapability.POINTER,
        )
        assertThat(controller.volume.value).isNull()
        assertThat(controller.connectionState.value).isEqualTo(ConnectionState.Disconnected)
    }

    // ---- pairing ----------------------------------------------------------------------------------

    @Test
    fun `connect when never paired requires ACCEPT_ON_TV pairing without touching the channel`() = test {
        val controller = controller()
        expectError(TvError.PairingRequired) { controller.connect() }
        assertThat(controller.connectionState.value).isEqualTo(ConnectionState.PairingRequired(PairingMethod.ACCEPT_ON_TV))
        assertThat(tv.channelRequests).isEmpty()
    }

    @Test
    fun `pairing accepted on the TV connects, persists token and pins the certificate`() = test {
        tv.prompt = FakeSamsungTv.Prompt.ACCEPT_LATER
        tv.acceptDelayMs = 500
        val controller = controller()

        assertThat(controller.startPairing()).isEqualTo(PairingMethod.ACCEPT_ON_TV)
        assertThat(controller.connectionState.value).isEqualTo(ConnectionState.PairingRequired(PairingMethod.ACCEPT_ON_TV))
        controller.finishPairing("")

        assertThat(controller.connectionState.value).isEqualTo(ConnectionState.Connected)
        assertThat(stored(SamsungController.KEY_TOKEN)).isEqualTo("tok-1")
        assertThat(stored(SamsungController.KEY_TRANSPORT)).isEqualTo("wss")
        assertThat(stored(SamsungController.KEY_FINGERPRINT)).isEqualTo(certificate.certificate.sha256Fingerprint())
        val url = tv.channelRequests.single().requestUrl!!
        assertThat(url.queryParameter("name")).isEqualTo("UmVtb3Rv") // base64("Remoto")
        assertThat(url.queryParameter("token")).isNull()
        assertThat(url.isHttps).isTrue()
    }

    @Test
    fun `startPairing returns NONE when the TV accepts immediately`() = test {
        tv.prompt = FakeSamsungTv.Prompt.ACCEPT_NOW
        val controller = controller()
        assertThat(controller.startPairing()).isEqualTo(PairingMethod.NONE)
        assertThat(controller.connectionState.value).isEqualTo(ConnectionState.Connected)
        controller.finishPairing("") // no-op once connected
        assertThat(stored(SamsungController.KEY_TOKEN)).isEqualTo("tok-1")
    }

    @Test
    fun `pairing denied on the TV is PairingRejected`() = test {
        tv.prompt = FakeSamsungTv.Prompt.DENY
        val controller = controller()
        val method = try {
            controller.startPairing()
        } catch (e: TvException) {
            assertThat(e.error).isEqualTo(TvError.PairingRejected)
            null
        }
        if (method != null) expectError(TvError.PairingRejected) { controller.finishPairing("") }
        assertThat(controller.connectionState.value).isEqualTo(ConnectionState.PairingRequired(PairingMethod.ACCEPT_ON_TV))
        assertThat(stored(SamsungController.KEY_TOKEN)).isNull()
        assertThat(stored(SamsungController.KEY_TRANSPORT)).isNull()
    }

    @Test
    fun `pairing not answered in time is PairingRejected`() = test {
        tv.prompt = FakeSamsungTv.Prompt.IGNORE
        val controller = controller(config = config(pairingTimeout = 700.milliseconds))
        assertThat(controller.startPairing()).isEqualTo(PairingMethod.ACCEPT_ON_TV)
        expectError(TvError.PairingRejected) { controller.finishPairing("") }
        assertThat(controller.connectionState.value).isEqualTo(ConnectionState.PairingRequired(PairingMethod.ACCEPT_ON_TV))
        assertThat(stored(SamsungController.KEY_TRANSPORT)).isNull()
    }

    @Test
    fun `prompt timing out on the TV is PairingRejected`() = test {
        tv.prompt = FakeSamsungTv.Prompt.TV_TIMEOUT
        val controller = controller()
        controller.startPairing()
        expectError(TvError.PairingRejected) { controller.finishPairing("") }
    }

    @Test
    fun `finishPairing without startPairing shows the prompt and waits`() = test {
        tv.prompt = FakeSamsungTv.Prompt.ACCEPT_LATER
        val controller = controller()
        controller.finishPairing("ignored")
        assertThat(controller.connectionState.value).isEqualTo(ConnectionState.Connected)
    }

    @Test
    fun `stored token is reused on the next connect without a prompt`() = test {
        val first = connected(after = FakeSamsungTv.Prompt.DENY)
        first.disconnect()

        val second = controller()
        second.connect()

        assertThat(second.connectionState.value).isEqualTo(ConnectionState.Connected)
        assertThat(tv.channelRequests.last().requestUrl!!.queryParameter("token")).isEqualTo("tok-1")
    }

    @Test
    fun `new token from the TV replaces the stored one`() = test {
        connected().disconnect()
        tv.validTokens.clear()
        tv.issueToken = "tok-2"
        tv.prompt = FakeSamsungTv.Prompt.ACCEPT_NOW // "allow" remembered on the TV: accepts with a fresh token
        controller().connect()
        assertThat(stored(SamsungController.KEY_TOKEN)).isEqualTo("tok-2")
    }

    @Test
    fun `stale token answered with unauthorized requires pairing and drops the token`() = test {
        connected().disconnect()
        tv.validTokens.clear()
        tv.prompt = FakeSamsungTv.Prompt.DENY

        val controller = controller()
        expectError(TvError.PairingRequired) { controller.connect() }

        assertThat(controller.connectionState.value).isEqualTo(ConnectionState.PairingRequired(PairingMethod.ACCEPT_ON_TV))
        assertThat(stored(SamsungController.KEY_TOKEN)).isNull()
    }

    @Test
    fun `stale token that makes the TV prompt again requires pairing`() = test {
        connected().disconnect()
        tv.validTokens.clear()
        tv.prompt = FakeSamsungTv.Prompt.IGNORE

        val controller = controller()
        expectError(TvError.PairingRequired) { controller.connect() }
        assertThat(controller.connectionState.value).isEqualTo(ConnectionState.PairingRequired(PairingMethod.ACCEPT_ON_TV))
    }

    @Test
    fun `changed TV certificate requires pairing and never sends the token`() = test {
        connected().disconnect()
        val impostor = httpsServer(newCertificate()).also { extraServers += it }
        impostor.dispatcher = tv
        impostor.start(InetAddress.getByName("127.0.0.1"), 0)

        val controller = controller(port = impostor.port)
        expectError(TvError.PairingRequired) { controller.connect() }

        assertThat(controller.connectionState.value).isEqualTo(ConnectionState.PairingRequired(PairingMethod.ACCEPT_ON_TV))
        assertThat(impostor.requestCount).isEqualTo(0)
        assertThat(stored(SamsungController.KEY_TOKEN)).isEqualTo("tok-1")

        // Pairing again trusts the new certificate.
        tv.prompt = FakeSamsungTv.Prompt.ACCEPT_NOW
        pair(controller)
        assertThat(stored(SamsungController.KEY_FINGERPRINT)).isNotEqualTo(certificate.certificate.sha256Fingerprint())
    }

    @Test
    fun `legacy TV without the secure port pairs over ws 8001 without token`() = test {
        tv.issueToken = null
        tv.tokenAuthSupport = null
        tv.prompt = FakeSamsungTv.Prompt.ACCEPT_LATER
        val controller = controller(port = closedPort())

        assertThat(controller.startPairing()).isEqualTo(PairingMethod.ACCEPT_ON_TV)
        controller.finishPairing("")

        assertThat(controller.connectionState.value).isEqualTo(ConnectionState.Connected)
        assertThat(stored(SamsungController.KEY_TRANSPORT)).isEqualTo("ws")
        assertThat(stored(SamsungController.KEY_TOKEN)).isNull()
        assertThat(stored(SamsungController.KEY_FINGERPRINT)).isNull()
        assertThat(tv.channelRequests.single().requestUrl!!.isHttps).isFalse()

        controller.disconnect()
        tv.prompt = FakeSamsungTv.Prompt.ACCEPT_NOW
        controller.connect()
        assertThat(controller.connectionState.value).isEqualTo(ConnectionState.Connected)
        assertThat(tv.channelRequests.last().requestUrl!!.isHttps).isFalse()
    }

    @Test
    fun `TokenAuthSupport false goes straight to the legacy channel`() = test {
        tv.tokenAuthSupport = "false"
        tv.issueToken = null
        val controller = controller()
        assertThat(controller.startPairing()).isEqualTo(PairingMethod.NONE)
        assertThat(stored(SamsungController.KEY_TRANSPORT)).isEqualTo("ws")
        assertThat(secure.requestCount).isEqualTo(0)
    }

    @Test
    fun `paired TV not answering is Unreachable`() = test {
        connected().disconnect()
        val controller = controller(port = closedPort(), config = config(legacyPort = closedPort()))
        expectError(TvError.Unreachable) { controller.connect() }
        assertThat(controller.connectionState.value).isEqualTo(ConnectionState.Failed(TvError.Unreachable))
    }

    // ---- keys -------------------------------------------------------------------------------------

    @Test
    fun `keys are sent as Click, Press and Release with Samsung codes`() = test {
        val controller = connected()
        controller.sendKey(RemoteKey.UP)
        controller.sendKey(RemoteKey.OK)
        controller.sendKey(RemoteKey.BACK)
        controller.sendKey(RemoteKey.VOLUME_UP, KeyAction.DOWN)
        controller.sendKey(RemoteKey.VOLUME_UP, KeyAction.UP)
        controller.sendKey(RemoteKey.DIGIT_7)
        controller.sendKey(RemoteKey.BLUE)
        eventually { tv.keyMessages().size == 7 }

        val sent = tv.keyMessages().map { it["Cmd"]!!.jsonPrimitive.content to it["DataOfCmd"]!!.jsonPrimitive.content }
        assertThat(sent).containsExactly(
            "Click" to "KEY_UP",
            "Click" to "KEY_ENTER",
            "Click" to "KEY_RETURN",
            "Press" to "KEY_VOLUP",
            "Release" to "KEY_VOLUP",
            "Click" to "KEY_7",
            "Click" to "KEY_CYAN",
        ).inOrder()
        val first = tv.messagesWithMethod("ms.remote.control").first()["params"]!!.jsonObject
        assertThat(first["Option"]!!.jsonPrimitive.content).isEqualTo("false")
        assertThat(first["TypeOfRemote"]!!.jsonPrimitive.content).isEqualTo("SendRemoteKey")
    }

    @Test
    fun `pointer mode - ProcessMouseDevice move and left click, scroll via channel keys`() = test {
        val controller = connected()
        assertThat(controller.capabilities).contains(TvCapability.POINTER)
        controller.movePointer(15, -4)
        controller.movePointer(0, 0) // ignored
        controller.pointerClick()
        controller.scroll(0, 2)
        controller.scroll(0, -1)
        eventually { tv.messagesWithMethod("ms.remote.control").size == 4 }
        val mouse = tv.messagesWithMethod("ms.remote.control").map { it["params"]!!.jsonObject }
            .filter { it["TypeOfRemote"]!!.jsonPrimitive.content == "ProcessMouseDevice" }
        assertThat(mouse).hasSize(2)
        assertThat(mouse[0]["Cmd"]!!.jsonPrimitive.content).isEqualTo("Move")
        val position = mouse[0]["Position"]!!.jsonObject
        assertThat(position["x"]!!.jsonPrimitive.content).isEqualTo("15")
        assertThat(position["y"]!!.jsonPrimitive.content).isEqualTo("-4")
        assertThat(position["Time"]!!.jsonPrimitive.content).isEqualTo("1700000000123")
        assertThat(mouse[1]["Cmd"]!!.jsonPrimitive.content).isEqualTo("LeftClick")
        assertThat(tv.keyMessages().map { it["DataOfCmd"]!!.jsonPrimitive.content }).containsExactly("KEY_CHDOWN", "KEY_CHUP").inOrder()
    }

    @Test
    fun `play pause alternates between KEY_PLAY and KEY_PAUSE`() = test {
        val controller = connected()
        repeat(3) { controller.sendKey(RemoteKey.PLAY_PAUSE) }
        eventually { tv.keyMessages().size == 3 }
        assertThat(tv.keyMessages().map { it["DataOfCmd"]!!.jsonPrimitive.content })
            .containsExactly("KEY_PLAY", "KEY_PAUSE", "KEY_PLAY").inOrder()
    }

    @Test
    fun `power keys follow the power state`() = test {
        val controller = connected()
        assertThat(controller.powerState.value).isEqualTo(PowerState.ON)
        controller.sendKey(RemoteKey.POWER_ON) // already on: nothing
        controller.sendKey(RemoteKey.POWER_OFF)
        eventually { tv.keyMessages().size == 1 }
        assertThat(tv.keyMessages().single()["DataOfCmd"]!!.jsonPrimitive.content).isEqualTo("KEY_POWER")

        tv.powerState = "standby"
        eventually { controller.powerState.value == PowerState.STANDBY } // refreshed shortly after the power key
        controller.sendKey(RemoteKey.POWER_OFF) // already in standby: nothing
        controller.sendKey(RemoteKey.POWER_ON)
        controller.sendKey(RemoteKey.POWER)
        eventually { tv.keyMessages().size == 3 }
        assertThat(tv.keyMessages().map { it["DataOfCmd"]!!.jsonPrimitive.content })
            .containsExactly("KEY_POWER", "KEY_POWER", "KEY_POWER")
    }

    @Test
    fun `DEL is unsupported`() = test {
        val controller = connected()
        expectError(TvError.Unsupported(TvCapability.KEYS)) { controller.sendKey(RemoteKey.DEL) }
    }

    @Test
    fun `keys while disconnected are Unreachable`() = test {
        val controller = controller()
        expectError(TvError.Unreachable) { controller.sendKey(RemoteKey.HOME) }
    }

    // ---- text -------------------------------------------------------------------------------------

    @Test
    fun `text is sent base64 encoded with SendInputString`() = test {
        val controller = connected()
        controller.sendText("Ciao è 🎬")
        eventually { tv.messagesWithMethod("ms.remote.control").isNotEmpty() }
        val params = tv.messagesWithMethod("ms.remote.control").single()["params"]!!.jsonObject
        assertThat(params["TypeOfRemote"]!!.jsonPrimitive.content).isEqualTo("SendInputString")
        assertThat(params["DataOfCmd"]!!.jsonPrimitive.content).isEqualTo("base64")
        val decoded = Base64.getDecoder().decode(params["Cmd"]!!.jsonPrimitive.content).decodeToString()
        assertThat(decoded).isEqualTo("Ciao è 🎬")
    }

    @Test
    fun `keyboard state follows ime events`() = test {
        val controller = connected()
        tv.broadcast("""{"event":"ms.remote.imeStart","data":""}""")
        eventually { controller.keyboardActive.value }
        tv.broadcast("""{"event":"ms.remote.imeEnd","data":""}""")
        eventually { !controller.keyboardActive.value }
    }

    // ---- apps -------------------------------------------------------------------------------------

    private fun launches() = tv.messagesWithMethod("ms.channel.emit")
        .map { it["params"]!!.jsonObject }
        .filter { it["event"]!!.jsonPrimitive.content == "ed.apps.launch" }
        .map { it["data"]!!.jsonObject.let { d -> d["appId"]!!.jsonPrimitive.content to d["action_type"]!!.jsonPrimitive.content } }

    @Test
    fun `apps launch through the installed app list`() = test {
        tv.installedApps = """[
            {"appId":"111299001912","app_type":2,"name":"YouTube","icon":"/a.png","is_lock":0},
            {"appId":"11101200001","app_type":4,"name":"Netflix","icon":"/b.png","is_lock":0},
            {"appId":"3201908099999","app_type":2,"name":"RaiPlay","icon":"/c.png","is_lock":0}
        ]"""
        val controller = connected()
        controller.launchApp(KnownApp.YOUTUBE)
        controller.launchApp(KnownApp.NETFLIX)
        controller.launchApp(KnownApp.RAIPLAY)
        expectError(TvError.Protocol("Disney+ is not installed on the TV")) { controller.launchApp(KnownApp.DISNEY_PLUS) }
        eventually { launches().size == 3 }

        assertThat(launches()).containsExactly(
            "111299001912" to "DEEP_LINK",
            "11101200001" to "NATIVE_LAUNCH",
            "3201908099999" to "DEEP_LINK",
        ).inOrder()
        val listRequests = tv.messagesWithMethod("ms.channel.emit")
            .count { it["params"]!!.jsonObject["event"]!!.jsonPrimitive.content == "ed.installedApp.get" }
        assertThat(listRequests).isEqualTo(1) // cached for the session
    }

    @Test
    fun `without an app list apps launch over REST, trying each known id`() = test {
        tv.installedApps = null
        tv.restApps += "11101200001"
        val controller = connected()
        controller.launchApp(KnownApp.NETFLIX)

        val posts = tv.restRequests.filter { it.method == "POST" }.map { it.path }
        assertThat(posts).containsExactly("/api/v2/applications/3201907018807", "/api/v2/applications/11101200001").inOrder()
        assertThat(launches()).isEmpty()
    }

    @Test
    fun `without an app list or REST the websocket launch is used`() = test {
        tv.installedApps = null
        val controller = connected()
        controller.launchApp(KnownApp.SPOTIFY)
        eventually { launches().isNotEmpty() }
        assertThat(launches().single()).isEqualTo("3201606009684" to "DEEP_LINK")
        expectError(TvError.Protocol("RaiPlay cannot be launched on this TV")) { controller.launchApp(KnownApp.RAIPLAY) }
    }

    // ---- power / device info ----------------------------------------------------------------------

    @Test
    fun `MAC address and device info come from api v2 without pairing`() = test {
        val controller = controller()
        assertThat(controller.fetchMacAddress()).isEqualTo("FC:F1:52:01:02:03")
        val info = controller.fetchDeviceInfo()
        assertThat(info.modelName).isEqualTo("QE55Q80TATXZT")
        assertThat(info.powerState).isEqualTo(PowerState.ON)
        assertThat(controller.powerState.value).isEqualTo(PowerState.ON)
    }

    @Test
    fun `power state is polled while connected`() = test {
        tv.prompt = FakeSamsungTv.Prompt.ACCEPT_NOW
        val controller = controller(config = config(pollInterval = 150.milliseconds))
        pair(controller)
        eventually { controller.powerState.value == PowerState.ON }
        tv.powerState = "standby"
        eventually { controller.powerState.value == PowerState.STANDBY }
        assertThat(controller.connectionState.value).isEqualTo(ConnectionState.Connected)
    }

    @Test
    fun `repeated poll failures mark the TV unreachable`() = test {
        tv.prompt = FakeSamsungTv.Prompt.ACCEPT_NOW
        val controller = controller(config = config(pollInterval = 100.milliseconds))
        pair(controller)
        tv.restAvailable = false
        controller.awaitState(ConnectionState.Failed(TvError.Unreachable))
        assertThat(controller.powerState.value).isEqualTo(PowerState.UNKNOWN)
    }

    // ---- connection lifecycle ---------------------------------------------------------------------

    @Test
    fun `an oversized message from the TV drops the connection instead of being parsed`() = test {
        val controller = connected()
        tv.broadcast("x".repeat(MAX_INBOUND_MESSAGE_CHARS + 1))
        controller.awaitState(ConnectionState.Failed(TvError.Unreachable))
    }

    @Test
    fun `socket drop moves to Failed Unreachable and connect recovers`() = test {
        val controller = connected()
        tv.dropAll()
        controller.awaitState(ConnectionState.Failed(TvError.Unreachable))
        expectError(TvError.Unreachable) { controller.sendKey(RemoteKey.HOME) }

        controller.connect()
        assertThat(controller.connectionState.value).isEqualTo(ConnectionState.Connected)
    }

    @Test
    fun `TV closing the channel moves to Failed Unreachable`() = test {
        val controller = connected()
        tv.broadcast("""{"event":"ms.channel.clientDisconnect"}""") // ignored
        assertThat(controller.connectionState.value).isEqualTo(ConnectionState.Connected)
        secure.shutdown()
        controller.awaitState(ConnectionState.Failed(TvError.Unreachable))
    }

    @Test
    fun `disconnect closes the session`() = test {
        val controller = connected()
        controller.disconnect()
        assertThat(controller.connectionState.value).isEqualTo(ConnectionState.Disconnected)
        assertThat(controller.powerState.value).isEqualTo(PowerState.UNKNOWN)
        delay(200)
        assertThat(controller.connectionState.value).isEqualTo(ConnectionState.Disconnected)
        expectError(TvError.Unreachable) { controller.sendKey(RemoteKey.HOME) }
    }
}
