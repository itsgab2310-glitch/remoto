package app.remoto.protocol.bravia

import app.cash.turbine.test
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
import app.remoto.core.model.VolumeState
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.net.InetAddress
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class)
class BraviaControllerTest {

    private val server = MockWebServer()
    private val tv = FakeSonyTv()
    private val store = InMemoryCredentialStore()
    private val scope = "bravia:tv-1"

    @Before
    fun setUp() {
        server.dispatcher = tv
        server.start(InetAddress.getByName("127.0.0.1"), 0)
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun device(port: Int = server.port) =
        TvDevice(id = "tv-1", name = "Bravia", host = "127.0.0.1", protocol = TvProtocol.SONY_BRAVIA, port = port)

    private fun TestScope.controller(port: Int = server.port): BraviaController =
        BraviaControllerFactory(store, StandardTestDispatcher(testScheduler), 5.seconds).create(device(port))

    private suspend fun withPsk(psk: String = "0000") = store.put(scope, BraviaController.KEY_PSK, psk.encodeToByteArray())

    private suspend inline fun expectError(expected: TvError, block: () -> Unit) {
        try {
            block()
            fail("Expected $expected")
        } catch (e: TvException) {
            assertThat(e.error).isEqualTo(expected)
        }
    }

    private fun FakeCall.params(): JsonArray = json!!["params"]!!.jsonArray

    // ---- JSON-RPC / PSK ----------------------------------------------------------------------

    @Test
    fun `factory exposes protocol and capabilities`() = runTest {
        val factory = BraviaControllerFactory(store)
        assertThat(factory.protocol).isEqualTo(TvProtocol.SONY_BRAVIA)
        assertThat(factory.create(device()).capabilities).containsExactly(
            TvCapability.KEYS, TvCapability.TEXT_INPUT, TvCapability.APP_LAUNCH, TvCapability.VOLUME_SET,
            TvCapability.VOLUME_STATE, TvCapability.POWER_STATE, TvCapability.POWER_ON_OVER_NETWORK,
        )
    }

    @Test
    fun `connect with PSK encodes JSON-RPC and sends X-Auth-PSK`() = runTest {
        withPsk()
        val c = controller()
        c.connect()
        assertThat(c.connectionState.value).isEqualTo(ConnectionState.Connected)

        val call = tv.callsTo("getSystemInformation").single()
        assertThat(call.path).isEqualTo("/sony/system")
        assertThat(call.request.method).isEqualTo("POST")
        assertThat(call.request.getHeader("X-Auth-PSK")).isEqualTo("0000")
        assertThat(call.request.getHeader("Content-Type")).startsWith("application/json")
        val json = call.json!!
        assertThat(json.keys).containsExactly("method", "id", "params", "version")
        assertThat(json["version"]!!.jsonPrimitive.content).isEqualTo("1.0")
        assertThat(json["params"]).isEqualTo(JsonArray(emptyList()))
        assertThat(json["id"]!!.jsonPrimitive.content.toInt()).isAtLeast(1)
        c.disconnect()
        assertThat(c.connectionState.value).isEqualTo(ConnectionState.Disconnected)
    }

    @Test
    fun `JSON-RPC error and malformed JSON map to Protocol`() = runTest {
        withPsk()
        val c = controller()
        tv.override("getApplicationList") { MockResponse().setBody("""{"error":[7,"Illegal State"],"id":1}""") }
        expectError(TvError.Protocol("getApplicationList failed: [7] Illegal State")) { c.launchApp(KnownApp.NETFLIX) }

        tv.override("getApplicationList") { MockResponse().setBody("<html>not json</html>") }
        try {
            c.launchApp(KnownApp.NETFLIX)
            fail()
        } catch (e: TvException) {
            assertThat(e.error).isInstanceOf(TvError.Protocol::class.java)
        }
    }

    @Test
    fun `JSON-RPC 403 error in a 200 response maps to PairingRequired`() = runTest {
        withPsk()
        val c = controller()
        tv.override("setActiveApp") { MockResponse().setBody("""{"error":[403,"Forbidden"],"id":1}""") }
        expectError(TvError.PairingRequired) { c.launchApp(KnownApp.NETFLIX) }
        assertThat(c.connectionState.value).isEqualTo(ConnectionState.PairingRequired(PairingMethod.PRE_SHARED_KEY))
    }

    // ---- PIN pairing -------------------------------------------------------------------------

    @Test
    fun `PIN pairing end to end persists cookie and reuses it`() = runTest {
        val c = controller()
        expectError(TvError.PairingRequired) { c.connect() }
        assertThat(c.connectionState.value).isEqualTo(ConnectionState.PairingRequired(PairingMethod.CODE_ON_TV))

        assertThat(c.startPairing()).isEqualTo(PairingMethod.CODE_ON_TV)
        val register = tv.callsTo("actRegister").single()
        assertThat(register.path).isEqualTo("/sony/accessControl")
        assertThat(register.request.getHeader("Authorization")).isNull()
        val params = register.params()
        val client = params[0].jsonObject
        assertThat(client["clientid"]!!.jsonPrimitive.content).startsWith("Remoto:")
        assertThat(client["nickname"]!!.jsonPrimitive.content).isEqualTo("Remoto")
        assertThat(client["level"]!!.jsonPrimitive.content).isEqualTo("private")
        assertThat(params[1].jsonArray[0].jsonObject["function"]!!.jsonPrimitive.content).isEqualTo("WOL")

        c.finishPairing("1234")
        assertThat(c.connectionState.value).isEqualTo(ConnectionState.Connected)
        val withPin = tv.callsTo("actRegister").last()
        assertThat(withPin.request.getHeader("Authorization")).isEqualTo(okhttp3.Credentials.basic("", "1234"))
        assertThat(withPin.params()[0].jsonObject["clientid"]).isEqualTo(client["clientid"])
        assertThat(store.string(scope, BraviaController.KEY_COOKIE)).isEqualTo("cookie-abc")
        assertThat(store.string(scope, BraviaController.KEY_PIN)).isEqualTo("1234")
        assertThat(store.string(scope, BraviaController.KEY_CLIENT_ID)).isEqualTo(client["clientid"]!!.jsonPrimitive.content)
        c.disconnect()

        // A fresh controller (e.g. after app restart) authenticates with the persisted cookie.
        val restarted = controller()
        restarted.connect()
        assertThat(restarted.connectionState.value).isEqualTo(ConnectionState.Connected)
        assertThat(tv.callsTo("getSystemInformation").last().request.getHeader("Cookie")).isEqualTo("auth=cookie-abc")
        restarted.disconnect()
    }

    @Test
    fun `wrong PIN is rejected`() = runTest {
        val c = controller()
        c.startPairing()
        expectError(TvError.PairingRejected) { c.finishPairing("9999") }
        assertThat(c.connectionState.value).isEqualTo(ConnectionState.PairingRequired(PairingMethod.CODE_ON_TV))
        assertThat(store.string(scope, BraviaController.KEY_COOKIE)).isNull()

        // Retrying with the right PIN still works.
        c.finishPairing("1234")
        assertThat(c.connectionState.value).isEqualTo(ConnectionState.Connected)
        c.disconnect()
    }

    @Test
    fun `startPairing reports PRE_SHARED_KEY when the TV refuses PIN registration`() = runTest {
        tv.override("actRegister") { MockResponse().setBody("""{"error":[40001,"Client Over Maximum"],"id":1}""") }
        val c = controller()
        assertThat(c.startPairing()).isEqualTo(PairingMethod.PRE_SHARED_KEY)
        assertThat(c.connectionState.value).isEqualTo(ConnectionState.PairingRequired(PairingMethod.PRE_SHARED_KEY))
    }

    @Test
    fun `finishPairing with a non-PIN code uses it as PSK and persists it`() = runTest {
        tv.psk = "my-secret"
        val c = controller()
        c.finishPairing("my-secret")
        assertThat(c.connectionState.value).isEqualTo(ConnectionState.Connected)
        assertThat(store.string(scope, BraviaController.KEY_PSK)).isEqualTo("my-secret")
        assertThat(tv.callsTo("actRegister")).isEmpty()
        c.disconnect()

        expectError(TvError.PairingRejected) { controller().usePreSharedKey("wrong") }
    }

    @Test
    fun `4-digit PSK typed during PIN pairing still works`() = runTest {
        tv.psk = "4321"
        val c = controller()
        c.startPairing()
        c.finishPairing("4321")
        assertThat(c.connectionState.value).isEqualTo(ConnectionState.Connected)
        assertThat(store.string(scope, BraviaController.KEY_PSK)).isEqualTo("4321")
        c.disconnect()
    }

    // ---- expired auth ------------------------------------------------------------------------

    @Test
    fun `expired cookie without stored PIN moves to PairingRequired`() = runTest {
        store.put(scope, BraviaController.KEY_COOKIE, "expired".encodeToByteArray())
        val c = controller()
        expectError(TvError.PairingRequired) { c.connect() }
        assertThat(c.connectionState.value).isEqualTo(ConnectionState.PairingRequired(PairingMethod.CODE_ON_TV))
    }

    @Test
    fun `expired cookie is renewed silently with the stored PIN`() = runTest {
        store.put(scope, BraviaController.KEY_CLIENT_ID, "Remoto:abc".encodeToByteArray())
        store.put(scope, BraviaController.KEY_PIN, "1234".encodeToByteArray())
        store.put(scope, BraviaController.KEY_COOKIE, "expired".encodeToByteArray())
        tv.cookie = "fresh"
        val c = controller()
        c.connect()
        assertThat(c.connectionState.value).isEqualTo(ConnectionState.Connected)
        assertThat(store.string(scope, BraviaController.KEY_COOKIE)).isEqualTo("fresh")
        c.disconnect()
    }

    @Test
    fun `auth revoked while connected moves to PairingRequired`() = runTest {
        withPsk()
        val c = controller()
        c.connect()
        tv.psk = "changed-on-tv"
        expectError(TvError.PairingRequired) { c.sendKey(RemoteKey.HOME) }
        assertThat(c.connectionState.value).isEqualTo(ConnectionState.PairingRequired(PairingMethod.PRE_SHARED_KEY))
    }

    @Test
    fun `auth revoked is detected by polling`() = runTest {
        withPsk()
        val c = controller()
        c.connect()
        runCurrent()
        tv.psk = "changed-on-tv"
        advanceTimeBy(5.seconds)
        runCurrent()
        assertThat(c.connectionState.value).isEqualTo(ConnectionState.PairingRequired(PairingMethod.PRE_SHARED_KEY))
        val polls = tv.callsTo("getPowerStatus").size
        advanceTimeBy(30.seconds)
        runCurrent()
        assertThat(tv.callsTo("getPowerStatus")).hasSize(polls)
    }

    // ---- IRCC --------------------------------------------------------------------------------

    @Test
    fun `IRCC SOAP request uses TV codes, then the fallback table`() = runTest {
        withPsk()
        val c = controller()
        c.sendKey(RemoteKey.OK)
        c.sendKey(RemoteKey.BACK)
        c.sendKey(RemoteKey.VOLUME_UP)

        val ircc = tv.calls.filter { it.path == "/sony/ircc" }
        assertThat(ircc).hasSize(3)
        val first = ircc[0]
        assertThat(first.request.getHeader("SOAPACTION")).isEqualTo("\"urn:schemas-sony-com:service:IRCC:1#X_SendIRCC\"")
        assertThat(first.request.getHeader("Content-Type")).startsWith("text/xml")
        assertThat(first.request.getHeader("X-Auth-PSK")).isEqualTo("0000")
        assertThat(first.body).contains("<s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\"")
        assertThat(first.body).contains("<u:X_SendIRCC xmlns:u=\"urn:schemas-sony-com:service:IRCC:1\">")
        assertThat(first.body).contains("<IRCCCode>TV-CONFIRM</IRCCCode>")
        assertThat(ircc[1].body).contains("<IRCCCode>AAAAAgAAAJcAAAAjAw==</IRCCCode>")
        assertThat(ircc[2].body).contains("<IRCCCode>AAAAAQAAAAEAAAASAw==</IRCCCode>")
        // The code list is fetched once and cached.
        assertThat(tv.callsTo("getRemoteControllerInfo")).hasSize(1)
    }

    @Test
    fun `code list failure falls back to built-in codes and is retried later`() = runTest {
        withPsk()
        tv.remoteInfoAvailable = false
        val c = controller()
        c.sendKey(RemoteKey.OK)
        c.sendKey(RemoteKey.HOME)
        val ircc = tv.calls.filter { it.path == "/sony/ircc" }
        assertThat(ircc[0].body).contains("<IRCCCode>AAAAAQAAAAEAAABlAw==</IRCCCode>")
        assertThat(ircc[1].body).contains("<IRCCCode>AAAAAQAAAAEAAABgAw==</IRCCCode>")
        assertThat(tv.callsTo("getRemoteControllerInfo")).hasSize(2)
    }

    @Test
    fun `DOWN presses once and UP is ignored`() = runTest {
        withPsk()
        val c = controller()
        c.sendKey(RemoteKey.UP, KeyAction.DOWN)
        c.sendKey(RemoteKey.UP, KeyAction.UP)
        val ircc = tv.calls.filter { it.path == "/sony/ircc" }
        assertThat(ircc).hasSize(1)
        assertThat(ircc[0].body).contains("<IRCCCode>AAAAAQAAAAEAAAB0Aw==</IRCCCode>")
    }

    @Test
    fun `PLAY_PAUSE alternates Pause and Play`() = runTest {
        withPsk()
        val c = controller()
        c.sendKey(RemoteKey.PLAY_PAUSE)
        c.sendKey(RemoteKey.PLAY_PAUSE)
        val ircc = tv.calls.filter { it.path == "/sony/ircc" }
        assertThat(ircc[0].body).contains("AAAAAgAAAJcAAAAZAw==")
        assertThat(ircc[1].body).contains("AAAAAgAAAJcAAAAaAw==")
    }

    @Test
    fun `keys without an IRCC code are Unsupported`() = runTest {
        withPsk()
        expectError(TvError.Unsupported(TvCapability.KEYS)) { controller().sendKey(RemoteKey.DEL) }
    }

    // ---- power -------------------------------------------------------------------------------

    @Test
    fun `power status mapping and setPowerStatus`() = runTest {
        withPsk()
        tv.power = "standby"
        val c = controller()
        c.connect()
        runCurrent()
        assertThat(c.powerState.value).isEqualTo(PowerState.STANDBY)
        assertThat(tv.callsTo("getVolumeInformation")).isEmpty() // no volume polling in standby

        c.sendKey(RemoteKey.POWER) // toggle: standby -> on
        val on = tv.callsTo("setPowerStatus").last()
        assertThat(on.params()[0].jsonObject["status"]).isEqualTo(JsonPrimitive(true))
        assertThat(c.powerState.value).isEqualTo(PowerState.ON)

        c.sendKey(RemoteKey.POWER_OFF)
        assertThat(tv.callsTo("setPowerStatus").last().params()[0].jsonObject["status"]).isEqualTo(JsonPrimitive(false))
        assertThat(c.powerState.value).isEqualTo(PowerState.STANDBY)

        c.powerOn()
        assertThat(tv.power).isEqualTo("active")
        c.disconnect()
    }

    @Test
    fun `power falls back to IRCC when setPowerStatus is unsupported`() = runTest {
        withPsk()
        tv.setPowerSupported = false
        tv.remoteInfoAvailable = false
        val c = controller()
        c.sendKey(RemoteKey.POWER_ON)
        c.sendKey(RemoteKey.POWER_OFF)
        val ircc = tv.calls.filter { it.path == "/sony/ircc" }
        assertThat(ircc[0].body).contains("<IRCCCode>AAAAAQAAAAEAAAAuAw==</IRCCCode>")
        assertThat(ircc[1].body).contains("<IRCCCode>AAAAAQAAAAEAAAAvAw==</IRCCCode>")
    }

    @Test
    fun `unknown power status maps to UNKNOWN`() = runTest {
        withPsk()
        tv.power = "weird"
        val c = controller()
        c.connect()
        runCurrent()
        assertThat(c.powerState.value).isEqualTo(PowerState.UNKNOWN)
        c.disconnect()
    }

    // ---- volume ------------------------------------------------------------------------------

    @Test
    fun `volume is polled with virtual time and stops after disconnect`() = runTest {
        withPsk()
        val c = controller()
        c.volume.test {
            assertThat(awaitItem()).isNull()
            c.connect()
            runCurrent()
            assertThat(awaitItem()).isEqualTo(VolumeState(20, 100, false))

            tv.volume = 31
            tv.muted = true
            advanceTimeBy(4.seconds)
            runCurrent()
            expectNoEvents()
            advanceTimeBy(1.seconds)
            runCurrent()
            assertThat(awaitItem()).isEqualTo(VolumeState(31, 100, true))

            c.disconnect()
            val polls = tv.callsTo("getVolumeInformation").size
            tv.volume = 5
            advanceTimeBy(60.seconds)
            runCurrent()
            expectNoEvents()
            assertThat(tv.callsTo("getVolumeInformation")).hasSize(polls)
        }
    }

    @Test
    fun `setVolume sends speaker target and clamps to max`() = runTest {
        withPsk()
        tv.maxVolume = 50
        val c = controller()
        c.setVolume(80)
        val call = tv.callsTo("setAudioVolume").single()
        assertThat(call.path).isEqualTo("/sony/audio")
        val p = call.params()[0].jsonObject
        assertThat(p["target"]!!.jsonPrimitive.content).isEqualTo("speaker")
        assertThat(p["volume"]).isEqualTo(JsonPrimitive("50"))
        assertThat(c.volume.value).isEqualTo(VolumeState(50, 50, false))

        c.setVolume(-3)
        assertThat(tv.callsTo("setAudioVolume").last().params()[0].jsonObject["volume"]).isEqualTo(JsonPrimitive("0"))
        assertThat(c.volume.value!!.level).isEqualTo(0)
    }

    @Test
    fun `polling marks the connection failed after repeated network errors`() = runTest {
        withPsk()
        val c = controller()
        c.connect()
        runCurrent()
        server.shutdown()
        repeat(3) {
            advanceTimeBy(5.seconds)
            runCurrent()
        }
        assertThat(c.connectionState.value).isEqualTo(ConnectionState.Failed(TvError.Unreachable))
        assertThat(c.powerState.value).isEqualTo(PowerState.UNKNOWN)
    }

    // ---- apps / text -------------------------------------------------------------------------

    @Test
    fun `launchApp maps KnownApp to the TV application list`() = runTest {
        withPsk()
        val c = controller()
        c.launchApp(KnownApp.NETFLIX) // by package in uri
        c.launchApp(KnownApp.DISNEY_PLUS) // by title
        c.launchApp(KnownApp.PRIME_VIDEO) // by title, case/space insensitive
        val uris = tv.callsTo("setActiveApp").map { it.params()[0].jsonObject["uri"]!!.jsonPrimitive.content }
        assertThat(uris).containsExactly(
            "com.sony.dtv.com.netflix.ninja.com.netflix.ninja.MainActivity",
            "com.sony.dtv.disney.plus.Main",
            "com.sony.dtv.amazon.Main",
        ).inOrder()
        assertThat(tv.callsTo("setActiveApp").first().path).isEqualTo("/sony/appControl")
        assertThat(tv.callsTo("getApplicationList")).hasSize(1)

        expectError(TvError.Protocol("RaiPlay is not installed on the TV")) { c.launchApp(KnownApp.RAIPLAY) }
        assertThat(tv.callsTo("getApplicationList")).hasSize(2) // refreshed once before giving up
    }

    @Test
    fun `sendText uses setTextForm 1_1 and falls back to 1_0`() = runTest {
        withPsk()
        val c = controller()
        c.sendText("ciao")
        val v11 = tv.callsTo("setTextForm").single()
        assertThat(v11.version).isEqualTo("1.1")
        assertThat(v11.params()[0]).isEqualTo(JsonObject(mapOf("text" to JsonPrimitive("ciao"))))

        tv.textFormV11Supported = false
        c.sendText("hello")
        val calls = tv.callsTo("setTextForm")
        assertThat(calls.map { it.version }).containsExactly("1.1", "1.1", "1.0").inOrder()
        assertThat(calls.last().params()).isEqualTo(JsonArray(listOf(JsonPrimitive("hello"))))
    }

    // ---- reachability / MAC ------------------------------------------------------------------

    @Test
    fun `unreachable host fails with Unreachable`() = runTest {
        withPsk()
        val closed = MockWebServer().apply { start(InetAddress.getByName("127.0.0.1"), 0) }
        val port = closed.port
        closed.shutdown()
        val c = controller(port)
        expectError(TvError.Unreachable) { c.connect() }
        assertThat(c.connectionState.value).isEqualTo(ConnectionState.Failed(TvError.Unreachable))
    }

    @Test
    fun `MAC comes from system information and is normalized`() = runTest {
        withPsk()
        val c = controller()
        assertThat(c.fetchMacAddress()).isEqualTo("FC:F1:52:AA:BB:CC")
        assertThat(c.fetchSystemInformation()).isEqualTo(BraviaSystemInfo("KD-55X75WL", "BRAVIA", "FC:F1:52:AA:BB:CC"))
        assertThat(tv.callsTo("getSystemInformation")).hasSize(1)
    }

    @Test
    fun `MAC falls back to the network interface serving the TV address`() = runTest {
        withPsk()
        tv.override("getSystemInformation") {
            MockResponse().setBody("""{"result":[{"model":"KD-55X75WL","macAddr":""}],"id":1}""")
        }
        val c = controller()
        assertThat(c.fetchMacAddress()).isEqualTo("AA:BB:CC:DD:EE:FF")
        val call = tv.callsTo("getNetworkSettings").single()
        assertThat(call.params()[0]).isEqualTo(JsonObject(mapOf("netif" to JsonPrimitive(""))))
    }
}
