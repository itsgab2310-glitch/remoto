package app.remoto.protocol.lg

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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.mockwebserver.MockWebServer
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.After
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

class LgWebOsControllerTest {

    private val server = MockWebServer()
    private val tv = FakeWebOsTv()
    private val store = InMemoryCredentialStore()
    private val scope = "lg:tv-1"
    private val controllers = mutableListOf<LgWebOsController>()
    private val extraServers = mutableListOf<MockWebServer>()

    @Before
    fun setUp() {
        server.dispatcher = tv
        server.start(InetAddress.getByName("127.0.0.1"), 0)
        tv.pointerBase = "ws://127.0.0.1:${server.port}"
    }

    @After
    fun tearDown() {
        runBlocking { controllers.forEach { it.disconnect() } }
        tv.shutdown()
        server.shutdown()
        extraServers.forEach { it.shutdown() }
    }

    private fun closedPort(): Int = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { it.localPort }

    private fun config(securePort: Int = closedPort(), plainPort: Int = server.port) = LgConfig(
        securePort = securePort,
        plainPort = plainPort,
        openTimeout = 2.seconds,
        responseTimeout = 2.seconds,
        pairingTimeout = 2.seconds,
        requestTimeout = 2.seconds,
    )

    private fun controller(config: LgConfig = config()): LgWebOsController =
        LgWebOsControllerFactory(store, Dispatchers.IO, config)
            .create(TvDevice(id = "tv-1", name = "LG OLED", host = "127.0.0.1", protocol = TvProtocol.LG_WEBOS))
            .also { controllers += it }

    private fun test(block: suspend CoroutineScope.() -> Unit) = runBlocking { withTimeout(30.seconds) { block() } }

    private suspend fun paired(key: String = "known-key") {
        tv.validKeys += key
        store.put(scope, LgWebOsController.KEY_CLIENT_KEY, key.encodeToByteArray())
    }

    private suspend fun connected(config: LgConfig = config()): LgWebOsController {
        paired()
        return controller(config).also {
            it.connect()
            eventually { assertThat(tv.requestsTo(Ssap.GET_VOLUME)).isNotEmpty() }
            eventually { assertThat(tv.requestsTo(Ssap.POWER_STATE)).isNotEmpty() }
        }
    }

    private suspend fun storedKey() = store.get(scope, LgWebOsController.KEY_CLIENT_KEY)?.decodeToString()

    private suspend inline fun expectError(expected: TvError, block: () -> Unit) {
        try {
            block()
            fail("Expected $expected")
        } catch (e: TvException) {
            assertThat(e.error).isEqualTo(expected)
        }
    }

    private suspend fun eventually(timeoutMs: Long = 3_000, assertion: () -> Unit) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (true) {
            try {
                return assertion()
            } catch (e: AssertionError) {
                if (System.currentTimeMillis() > deadline) throw e
                delay(20)
            }
        }
    }

    private fun frame(name: String) = "type:button\nname:$name\n\n"

    // ---- factory / pairing ---------------------------------------------------------------------

    @Test
    fun `factory exposes protocol and capabilities`() {
        val factory = LgWebOsControllerFactory(store)
        assertThat(factory.protocol).isEqualTo(TvProtocol.LG_WEBOS)
        assertThat(controller().capabilities).containsExactly(
            TvCapability.KEYS, TvCapability.TEXT_INPUT, TvCapability.APP_LAUNCH,
            TvCapability.VOLUME_SET, TvCapability.VOLUME_STATE, TvCapability.POWER_STATE, TvCapability.POINTER,
        )
    }

    @Test
    fun `connect without client key requires pairing and shows nothing on the TV`() = test {
        val c = controller()
        expectError(TvError.PairingRequired) { c.connect() }
        assertThat(c.connectionState.value).isEqualTo(ConnectionState.PairingRequired(PairingMethod.ACCEPT_ON_TV))
        assertThat(tv.registrations).isEmpty()
        expectError(TvError.PairingRequired) { c.sendKey(RemoteKey.UP) }
    }

    @Test
    fun `prompt accepted - client key persisted and connected`() = test {
        val c = controller()
        assertThat(c.startPairing()).isEqualTo(PairingMethod.ACCEPT_ON_TV)
        assertThat(c.connectionState.value).isEqualTo(ConnectionState.PairingRequired(PairingMethod.ACCEPT_ON_TV))
        c.finishPairing("")
        assertThat(c.connectionState.value).isEqualTo(ConnectionState.Connected)
        assertThat(storedKey()).isEqualTo("key-1")

        val register = tv.registrations.single()
        assertThat(register.containsKey("client-key")).isFalse()
        assertThat(register["pairingType"]!!.jsonPrimitive.content).isEqualTo("PROMPT")
        assertThat(register["forcePairing"]!!.jsonPrimitive.content).isEqualTo("false")
        val manifest = register["manifest"]!!.jsonObject
        val permissions = (manifest["permissions"]!!.jsonArray + manifest["signed"]!!.jsonObject["permissions"]!!.jsonArray)
            .map { it.jsonPrimitive.content }
        assertThat(permissions).containsAtLeast(
            "LAUNCH", "LAUNCH_WEBAPP", "APP_TO_APP", "CONTROL_AUDIO", "CONTROL_DISPLAY", "CONTROL_INPUT_JOYSTICK",
            "CONTROL_INPUT_MEDIA_PLAYBACK", "CONTROL_INPUT_TV", "CONTROL_INPUT_TEXT", "CONTROL_MOUSE_AND_KEYBOARD",
            "CONTROL_POWER", "READ_APP_STATUS", "READ_CURRENT_CHANNEL", "READ_INPUT_DEVICE_LIST", "READ_NETWORK_STATE",
            "READ_TV_CHANNEL_LIST", "READ_POWER_STATE", "READ_INSTALLED_APPS", "CONTROL_TV_SCREEN",
            "WRITE_NOTIFICATION_TOAST",
        )
        assertThat(manifest["signatures"]!!.jsonArray).isNotEmpty()
    }

    @Test
    fun `finishPairing alone starts the prompt and waits for acceptance`() = test {
        val c = controller()
        c.connectionState.test {
            assertThat(awaitItem()).isEqualTo(ConnectionState.Disconnected)
            val pairing = async { c.finishPairing("") }
            assertThat(awaitItem()).isEqualTo(ConnectionState.PairingRequired(PairingMethod.ACCEPT_ON_TV))
            assertThat(awaitItem()).isEqualTo(ConnectionState.Connected)
            pairing.await()
        }
        assertThat(storedKey()).isEqualTo("key-1")
    }

    @Test
    fun `prompt denied - PairingRejected and nothing stored`() = test {
        tv.prompt = FakeWebOsTv.Prompt.DENY
        val c = controller()
        assertThat(c.startPairing()).isEqualTo(PairingMethod.ACCEPT_ON_TV)
        expectError(TvError.PairingRejected) { c.finishPairing("") }
        assertThat(c.connectionState.value).isEqualTo(ConnectionState.PairingRequired(PairingMethod.ACCEPT_ON_TV))
        assertThat(storedKey()).isNull()
    }

    @Test
    fun `prompt not answered in time - PairingRejected`() = test {
        tv.prompt = FakeWebOsTv.Prompt.IGNORE
        val c = controller(config().copy(pairingTimeout = 300.milliseconds))
        assertThat(c.startPairing()).isEqualTo(PairingMethod.ACCEPT_ON_TV)
        expectError(TvError.PairingRejected) { c.finishPairing("") }
        assertThat(storedKey()).isNull()
        // A new attempt shows the prompt again.
        tv.prompt = FakeWebOsTv.Prompt.ACCEPT
        assertThat(c.startPairing()).isEqualTo(PairingMethod.ACCEPT_ON_TV)
        c.finishPairing("")
        assertThat(c.connectionState.value).isEqualTo(ConnectionState.Connected)
        assertThat(tv.registrations).hasSize(2)
    }

    @Test
    fun `stored client key is sent and reused without prompt`() = test {
        paired("known-key")
        val c = controller()
        c.connect()
        assertThat(c.connectionState.value).isEqualTo(ConnectionState.Connected)
        assertThat(tv.registrations.single()["client-key"]!!.jsonPrimitive.content).isEqualTo("known-key")
        c.disconnect()
        assertThat(c.connectionState.value).isEqualTo(ConnectionState.Disconnected)

        c.connect()
        assertThat(tv.registrations).hasSize(2)
        assertThat(tv.registrations.last()["client-key"]!!.jsonPrimitive.content).isEqualTo("known-key")
        assertThat(storedKey()).isEqualTo("known-key")
        // startPairing on an accepted key: nothing to do.
        assertThat(c.startPairing()).isEqualTo(PairingMethod.NONE)
    }

    @Test
    fun `startPairing with a valid stored key connects without prompt`() = test {
        paired("known-key")
        val c = controller()
        assertThat(c.startPairing()).isEqualTo(PairingMethod.NONE)
        assertThat(c.connectionState.value).isEqualTo(ConnectionState.Connected)
    }

    @Test
    fun `stale key - TV prompts, connect reports PairingRequired, finishPairing continues the same attempt`() = test {
        store.put(scope, LgWebOsController.KEY_CLIENT_KEY, "stale".encodeToByteArray())
        tv.promptDelayMs = 400
        val c = controller()
        expectError(TvError.PairingRequired) { c.connect() }
        assertThat(c.connectionState.value).isEqualTo(ConnectionState.PairingRequired(PairingMethod.ACCEPT_ON_TV))
        assertThat(c.startPairing()).isEqualTo(PairingMethod.ACCEPT_ON_TV)
        c.finishPairing("")
        assertThat(c.connectionState.value).isEqualTo(ConnectionState.Connected)
        assertThat(storedKey()).isEqualTo("key-1")
        assertThat(tv.registrations).hasSize(1)
    }

    @Test
    fun `stale key refused with error - key dropped, pairing required`() = test {
        store.put(scope, LgWebOsController.KEY_CLIENT_KEY, "stale".encodeToByteArray())
        tv.rejectUnknownKeys = true
        val c = controller()
        expectError(TvError.PairingRequired) { c.connect() }
        assertThat(c.connectionState.value).isEqualTo(ConnectionState.PairingRequired(PairingMethod.ACCEPT_ON_TV))
        assertThat(storedKey()).isNull()
        // Fresh pairing works afterwards.
        tv.rejectUnknownKeys = false
        assertThat(c.startPairing()).isEqualTo(PairingMethod.ACCEPT_ON_TV)
        c.finishPairing("")
        assertThat(storedKey()).isEqualTo("key-1")
    }

    @Test
    fun `TV unreachable - Failed Unreachable`() = test {
        paired()
        val c = controller(config(plainPort = closedPort()))
        expectError(TvError.Unreachable) { c.connect() }
        assertThat(c.connectionState.value).isEqualTo(ConnectionState.Failed(TvError.Unreachable))
    }

    // ---- transport -----------------------------------------------------------------------------

    @Test
    fun `wss refused - falls back to ws`() = test {
        paired()
        val c = controller(config(securePort = closedPort(), plainPort = server.port))
        c.connect()
        assertThat(c.connectionState.value).isEqualTo(ConnectionState.Connected)
        assertThat(store.get(scope, LgWebOsController.KEY_CERT_FINGERPRINT)).isNull()
    }

    private fun tlsServer(tv: FakeWebOsTv, certificate: HeldCertificate): MockWebServer {
        val tls = MockWebServer()
        tls.useHttps(HandshakeCertificates.Builder().heldCertificate(certificate).build().sslSocketFactory(), false)
        tls.dispatcher = tv
        tls.start(InetAddress.getByName("127.0.0.1"), 0)
        tv.pointerBase = "wss://127.0.0.1:${tls.port}"
        extraServers += tls
        return tls
    }

    private fun certificate(cn: String) = HeldCertificate.Builder().commonName(cn).addSubjectAlternativeName("lgsmarttv.lan").build()

    @Test
    fun `wss with self-signed certificate - pinned on first use, pointer socket over TLS`() = test {
        val certificate = certificate("LGE TV SSG")
        val tls = tlsServer(tv, certificate)
        val c = controller(config(securePort = tls.port, plainPort = closedPort()))
        assertThat(c.startPairing()).isEqualTo(PairingMethod.ACCEPT_ON_TV)
        c.finishPairing("")
        assertThat(c.connectionState.value).isEqualTo(ConnectionState.Connected)
        assertThat(store.get(scope, LgWebOsController.KEY_CERT_FINGERPRINT)?.decodeToString())
            .isEqualTo(PinningTrustManager.fingerprint(certificate.certificate))

        c.sendKey(RemoteKey.UP)
        eventually { assertThat(tv.pointerFrames).containsExactly(frame("UP")) }

        // Reconnects with the same certificate.
        c.disconnect()
        c.connect()
        assertThat(c.connectionState.value).isEqualTo(ConnectionState.Connected)
        assertThat(tv.registrations.last()["client-key"]!!.jsonPrimitive.content).isEqualTo("key-1")
    }

    @Test
    fun `certificate change - key never sent, credentials dropped, pairing required`() = test {
        val other = FakeWebOsTv()
        try {
            val tls = tlsServer(other, certificate("impostor"))
            store.put(scope, LgWebOsController.KEY_CLIENT_KEY, "known-key".encodeToByteArray())
            store.put(scope, LgWebOsController.KEY_CERT_FINGERPRINT, "AA:BB".encodeToByteArray())
            val c = controller(config(securePort = tls.port, plainPort = server.port))
            expectError(TvError.PairingRequired) { c.connect() }
            assertThat(c.connectionState.value).isEqualTo(ConnectionState.PairingRequired(PairingMethod.ACCEPT_ON_TV))
            assertThat(other.registrations).isEmpty()
            assertThat(tv.registrations).isEmpty() // no downgrade to ws either
            assertThat(storedKey()).isNull()
            assertThat(store.get(scope, LgWebOsController.KEY_CERT_FINGERPRINT)).isNull()

            // Re-pairing trusts the new certificate.
            assertThat(c.startPairing()).isEqualTo(PairingMethod.ACCEPT_ON_TV)
            c.finishPairing("")
            assertThat(other.registrations.single().containsKey("client-key")).isFalse()
            assertThat(store.get(scope, LgWebOsController.KEY_CERT_FINGERPRINT)).isNotNull()
        } finally {
            other.shutdown()
        }
    }

    @Test
    fun `pinned TV does not downgrade to plain ws`() = test {
        paired()
        store.put(scope, LgWebOsController.KEY_CERT_FINGERPRINT, "AA:BB".encodeToByteArray())
        val c = controller(config(securePort = closedPort(), plainPort = server.port))
        expectError(TvError.Unreachable) { c.connect() }
        assertThat(tv.registrations).isEmpty()
    }

    // ---- state -------------------------------------------------------------------------------

    @Test
    fun `volume subscription feeds VolumeState`() = test {
        val c = connected()
        eventually { assertThat(c.volume.value).isEqualTo(VolumeState(12, 100, false)) }
        assertThat(tv.requestsTo(Ssap.GET_VOLUME).single().type).isEqualTo("subscribe")

        c.volume.test {
            assertThat(awaitItem()).isEqualTo(VolumeState(12, 100, false))
            tv.push(Ssap.GET_VOLUME, buildJsonObject { put("volume", 20); put("muted", true) })
            assertThat(awaitItem()).isEqualTo(VolumeState(20, 100, true))
            tv.push(Ssap.GET_VOLUME, buildJsonObject { putJsonObject("volumeStatus") { put("volume", 7); put("muteStatus", false); put("maxVolume", 50) } })
            assertThat(awaitItem()).isEqualTo(VolumeState(7, 50, false))
        }
    }

    @Test
    fun `volume subscription refused - read once`() = test {
        tv.refusedSubscriptions += Ssap.GET_VOLUME
        val c = connected()
        eventually { assertThat(c.volume.value).isEqualTo(VolumeState(12, 100, false)) }
    }

    @Test
    fun `setVolume sends level and clamps`() = test {
        val c = connected()
        eventually { assertThat(c.volume.value).isNotNull() }
        c.setVolume(30)
        assertThat(tv.requestsTo(Ssap.SET_VOLUME).last().payload).isEqualTo(buildJsonObject { put("volume", 30) })
        eventually { assertThat(c.volume.value).isEqualTo(VolumeState(30, 100, false)) }
        c.setVolume(500)
        assertThat(tv.requestsTo(Ssap.SET_VOLUME).last().payload).isEqualTo(buildJsonObject { put("volume", 100) })
        c.setVolume(-3)
        assertThat(tv.requestsTo(Ssap.SET_VOLUME).last().payload).isEqualTo(buildJsonObject { put("volume", 0) })
    }

    @Test
    fun `mute toggles from the known state`() = test {
        val c = connected()
        eventually { assertThat(c.volume.value?.muted).isFalse() }
        c.sendKey(RemoteKey.MUTE)
        assertThat(tv.requestsTo(Ssap.SET_MUTE).last().payload).isEqualTo(buildJsonObject { put("mute", true) })
        eventually { assertThat(c.volume.value?.muted).isTrue() }
        c.sendKey(RemoteKey.MUTE)
        assertThat(tv.requestsTo(Ssap.SET_MUTE).last().payload).isEqualTo(buildJsonObject { put("mute", false) })
    }

    @Test
    fun `power state subscription`() = test {
        val c = connected()
        eventually { assertThat(c.powerState.value).isEqualTo(PowerState.ON) }
        tv.push(Ssap.POWER_STATE, buildJsonObject { put("state", "Active Standby") })
        eventually { assertThat(c.powerState.value).isEqualTo(PowerState.STANDBY) }
        tv.push(Ssap.POWER_STATE, buildJsonObject { put("state", "Screen Off") })
        eventually { assertThat(c.powerState.value).isEqualTo(PowerState.ON) }
        tv.push(Ssap.POWER_STATE, buildJsonObject { put("state", "Active"); put("processing", "Request Power Off") })
        eventually { assertThat(c.powerState.value).isEqualTo(PowerState.STANDBY) }
    }

    @Test
    fun `power state service missing - assumed ON`() = test {
        tv.errors[Ssap.POWER_STATE] = "404 no such service or method"
        val c = connected()
        eventually { assertThat(c.powerState.value).isEqualTo(PowerState.ON) }
    }

    @Test
    fun `turnOff then the TV drops the socket`() = test {
        val c = connected()
        c.sendKey(RemoteKey.POWER_OFF)
        assertThat(tv.uris()).contains(Ssap.TURN_OFF)
        assertThat(c.powerState.value).isEqualTo(PowerState.STANDBY)
        tv.dropMain()
        eventually { assertThat(c.connectionState.value).isEqualTo(ConnectionState.Failed(TvError.Unreachable)) }
        assertThat(c.powerState.value).isEqualTo(PowerState.STANDBY)
    }

    @Test
    fun `socket drop - Failed Unreachable, commands fail, reconnect works`() = test {
        val c = connected()
        eventually { assertThat(c.volume.value).isNotNull() }
        tv.dropMain()
        eventually { assertThat(c.connectionState.value).isEqualTo(ConnectionState.Failed(TvError.Unreachable)) }
        assertThat(c.volume.value).isNull()
        assertThat(c.powerState.value).isEqualTo(PowerState.UNKNOWN)
        expectError(TvError.Unreachable) { c.sendKey(RemoteKey.VOLUME_UP) }
        c.connect()
        assertThat(c.connectionState.value).isEqualTo(ConnectionState.Connected)
        c.sendKey(RemoteKey.VOLUME_UP)
        assertThat(tv.uris()).contains(Ssap.VOLUME_UP)
    }

    @Test
    fun `request error and timeout map to Protocol and Timeout`() = test {
        val c = connected(config().copy(requestTimeout = 300.milliseconds))
        tv.errors[Ssap.CHANNEL_UP] = "401 insufficient permissions"
        expectError(TvError.Protocol("${Ssap.CHANNEL_UP}: 401 insufficient permissions")) { c.sendKey(RemoteKey.CHANNEL_UP) }
        tv.handlers[Ssap.CHANNEL_DOWN] = { Thread.sleep(1_000); buildJsonObject { } }
        expectError(TvError.Timeout) { c.sendKey(RemoteKey.CHANNEL_DOWN) }
    }

    // ---- keys / text / apps ------------------------------------------------------------------

    @Test
    fun `d-pad keys go to the pointer socket as button frames`() = test {
        val c = connected()
        for (key in listOf(RemoteKey.UP, RemoteKey.DOWN, RemoteKey.LEFT, RemoteKey.RIGHT, RemoteKey.OK, RemoteKey.BACK, RemoteKey.HOME)) {
            c.sendKey(key)
        }
        c.sendKey(RemoteKey.UP, KeyAction.DOWN)
        c.sendKey(RemoteKey.UP, KeyAction.UP) // no-op: no hold on webOS
        eventually {
            assertThat(tv.pointerFrames).containsExactly(
                frame("UP"), frame("DOWN"), frame("LEFT"), frame("RIGHT"), frame("ENTER"), frame("BACK"), frame("HOME"), frame("UP"),
            ).inOrder()
        }
        assertThat(tv.requestsTo(Ssap.POINTER_SOCKET)).hasSize(1)
    }

    @Test
    fun `pointer mode - move, scroll and click frames on the pointer socket`() = test {
        val c = connected()
        assertThat(c.capabilities).contains(TvCapability.POINTER)
        c.movePointer(12, -7)
        c.movePointer(0, 0) // ignored
        c.scroll(0, 3)
        c.pointerClick()
        eventually {
            assertThat(tv.pointerFrames).containsExactly(
                "type:move\ndx:12\ndy:-7\ndown:0\n\n",
                "type:scroll\ndx:0\ndy:3\n\n",
                "type:click\n\n",
            ).inOrder()
        }
        assertThat(tv.requestsTo(Ssap.POINTER_SOCKET)).hasSize(1)
    }

    @Test
    fun `pointer socket reopened after it drops`() = test {
        val c = connected()
        c.sendKey(RemoteKey.UP)
        eventually { assertThat(tv.pointerFrames).hasSize(1) }
        tv.dropPointers()
        delay(200)
        c.sendKey(RemoteKey.DOWN)
        eventually { assertThat(tv.pointerFrames).containsExactly(frame("UP"), frame("DOWN")).inOrder() }
        assertThat(tv.requestsTo(Ssap.POINTER_SOCKET)).hasSize(2)
        assertThat(c.connectionState.value).isEqualTo(ConnectionState.Connected)
    }

    @Test
    fun `text goes through the IME`() = test {
        val c = connected()
        c.sendText("ciao è")
        c.sendText("")
        c.sendKey(RemoteKey.DEL)
        c.sendKey(RemoteKey.ENTER)
        val insert = tv.requestsTo(Ssap.INSERT_TEXT).single()
        assertThat(insert.payload).isEqualTo(buildJsonObject { put("text", "ciao è"); put("replace", 0) })
        assertThat(tv.requestsTo(Ssap.DELETE_CHARACTERS).single().payload).isEqualTo(buildJsonObject { put("count", 1) })
        assertThat(tv.requestsTo(Ssap.SEND_ENTER)).hasSize(1)
    }

    @Test
    fun `known apps launch by webOS id`() = test {
        val c = connected()
        c.launchApp(KnownApp.NETFLIX)
        c.launchApp(KnownApp.YOUTUBE)
        c.launchApp(KnownApp.PRIME_VIDEO)
        c.launchApp(KnownApp.DISNEY_PLUS)
        assertThat(tv.requestsTo(Ssap.LAUNCH).map { it.payload!!["id"]!!.jsonPrimitive.content })
            .containsExactly("netflix", "youtube.leanback.v4", "amazon", "com.disney.disneyplus-prod").inOrder()
        assertThat(tv.requestsTo(Ssap.LAUNCH_POINTS)).isEmpty()
    }

    @Test
    fun `launch falls back to launch points by title`() = test {
        tv.installedApps += listOf("it.rai.raiplay.tv", "com.spotify.webos.v2", "youtube.leanback.kids", "youtube.leanback.v5")
        tv.installedApps -= setOf("youtube.leanback.v4")
        tv.launchPoints = listOf(
            "youtube.leanback.kids" to "YouTube Kids",
            "youtube.leanback.v5" to "YouTube",
            "it.rai.raiplay.tv" to "RaiPlay",
            "com.spotify.webos.v2" to "Spotify - Music and Podcasts",
        )
        val c = connected()
        c.launchApp(KnownApp.RAIPLAY)
        c.launchApp(KnownApp.YOUTUBE)
        c.launchApp(KnownApp.SPOTIFY)
        assertThat(tv.requestsTo(Ssap.LAUNCH).map { it.payload!!["id"]!!.jsonPrimitive.content }).containsExactly(
            "it.rai.raiplay.tv",
            "youtube.leanback.v4", "youtube.leanback.v5",
            "spotify-beehive", "com.spotify.webos.v2",
        ).inOrder()
        assertThat(tv.requestsTo(Ssap.LAUNCH_POINTS)).hasSize(1) // cached per session
    }

    @Test
    fun `app not installed - Protocol`() = test {
        val c = connected()
        try {
            c.launchApp(KnownApp.SPOTIFY)
            fail()
        } catch (e: TvException) {
            assertThat(e.error).isEqualTo(TvError.Protocol("Spotify is not installed on LG OLED"))
        }
    }

    @Test
    fun `MAC address from connection manager`() = test {
        tv.handlers[Ssap.CONNECTION_STATUS] = { buildJsonObject { putJsonObject("wired") { put("state", "disconnected") }; putJsonObject("wifi") { put("state", "connected") } } }
        tv.handlers[Ssap.CONNECTION_INFO] = {
            buildJsonObject {
                putJsonObject("wiredInfo") { put("macAddress", "a8:23:fe:01:02:03") }
                putJsonObject("wifiInfo") { put("macAddress", "a8:23:fe:0a:0b:0c") }
            }
        }
        val c = connected()
        assertThat(c.fetchMacAddress()).isEqualTo("A8:23:FE:0A:0B:0C")

        tv.handlers.remove(Ssap.CONNECTION_INFO)
        tv.errors[Ssap.CONNECTION_INFO] = "401 insufficient permissions"
        tv.handlers[Ssap.SYSTEM_INFO] = { buildJsonObject { put("modelName", "OLED55C3"); putJsonObject("network") { put("macAddress", "a823fe112233") } } }
        assertThat(c.fetchMacAddress()).isEqualTo("A8:23:FE:11:22:33")

        c.disconnect()
        assertThat(c.fetchMacAddress()).isNull()
    }

    // ---- full key mapping ------------------------------------------------------------------------

    private sealed interface Expect {
        data class Frame(val name: String) : Expect
        data class Uri(val uri: String) : Expect
        data class Launch(val id: String) : Expect
    }

    private val expected: Map<RemoteKey, Expect> = mapOf(
        RemoteKey.POWER to Expect.Uri(Ssap.TURN_OFF),
        RemoteKey.POWER_ON to Expect.Uri(Ssap.TURN_ON_SCREEN),
        RemoteKey.POWER_OFF to Expect.Uri(Ssap.TURN_OFF),
        RemoteKey.UP to Expect.Frame("UP"),
        RemoteKey.DOWN to Expect.Frame("DOWN"),
        RemoteKey.LEFT to Expect.Frame("LEFT"),
        RemoteKey.RIGHT to Expect.Frame("RIGHT"),
        RemoteKey.OK to Expect.Frame("ENTER"),
        RemoteKey.BACK to Expect.Frame("BACK"),
        RemoteKey.HOME to Expect.Frame("HOME"),
        RemoteKey.MENU to Expect.Frame("MENU"),
        RemoteKey.PLAY to Expect.Uri(Ssap.PLAY),
        RemoteKey.PAUSE to Expect.Uri(Ssap.PAUSE),
        RemoteKey.PLAY_PAUSE to Expect.Uri(Ssap.PAUSE),
        RemoteKey.STOP to Expect.Uri(Ssap.STOP),
        RemoteKey.FAST_FORWARD to Expect.Uri(Ssap.FAST_FORWARD),
        RemoteKey.REWIND to Expect.Uri(Ssap.REWIND),
        RemoteKey.NEXT to Expect.Frame("FASTFORWARD"),
        RemoteKey.PREVIOUS to Expect.Frame("REWIND"),
        RemoteKey.VOLUME_UP to Expect.Uri(Ssap.VOLUME_UP),
        RemoteKey.VOLUME_DOWN to Expect.Uri(Ssap.VOLUME_DOWN),
        RemoteKey.MUTE to Expect.Uri(Ssap.SET_MUTE),
        RemoteKey.CHANNEL_UP to Expect.Uri(Ssap.CHANNEL_UP),
        RemoteKey.CHANNEL_DOWN to Expect.Uri(Ssap.CHANNEL_DOWN),
        RemoteKey.INPUT to Expect.Frame("INPUT_HUB"),
        RemoteKey.INFO to Expect.Frame("INFO"),
        RemoteKey.GUIDE to Expect.Frame("GUIDE"),
        RemoteKey.SETTINGS to Expect.Frame("QMENU"),
        RemoteKey.SEARCH to Expect.Launch(LgKeys.SEARCH_APP),
        RemoteKey.ASSISTANT to Expect.Launch(LgKeys.VOICE_APP),
        RemoteKey.CAPTIONS to Expect.Frame("CC"),
        RemoteKey.DIGIT_0 to Expect.Frame("0"),
        RemoteKey.DIGIT_1 to Expect.Frame("1"),
        RemoteKey.DIGIT_2 to Expect.Frame("2"),
        RemoteKey.DIGIT_3 to Expect.Frame("3"),
        RemoteKey.DIGIT_4 to Expect.Frame("4"),
        RemoteKey.DIGIT_5 to Expect.Frame("5"),
        RemoteKey.DIGIT_6 to Expect.Frame("6"),
        RemoteKey.DIGIT_7 to Expect.Frame("7"),
        RemoteKey.DIGIT_8 to Expect.Frame("8"),
        RemoteKey.DIGIT_9 to Expect.Frame("9"),
        RemoteKey.RED to Expect.Frame("RED"),
        RemoteKey.GREEN to Expect.Frame("GREEN"),
        RemoteKey.YELLOW to Expect.Frame("YELLOW"),
        RemoteKey.BLUE to Expect.Frame("BLUE"),
        RemoteKey.DEL to Expect.Uri(Ssap.DELETE_CHARACTERS),
        RemoteKey.ENTER to Expect.Uri(Ssap.SEND_ENTER),
    )

    @Test
    fun `every RemoteKey produces the expected TV traffic`() = test {
        assertThat(expected.keys).containsExactlyElementsIn(RemoteKey.entries)
        tv.installedApps += listOf(LgKeys.SEARCH_APP, LgKeys.VOICE_APP)
        val c = connected()
        eventually { assertThat(c.volume.value).isNotNull() }
        for (key in RemoteKey.entries) {
            val framesBefore = tv.pointerFrames.size
            val requestsBefore = tv.received.size
            c.sendKey(key)
            when (val expect = expected.getValue(key)) {
                is Expect.Frame -> eventually {
                    assertThat(tv.pointerFrames.drop(framesBefore)).containsExactly(frame(expect.name))
                }
                is Expect.Uri -> assertThat(tv.received.drop(requestsBefore).map { it.uri }).contains(expect.uri)
                is Expect.Launch -> assertThat(tv.received.drop(requestsBefore).filter { it.uri == Ssap.LAUNCH }
                    .map { it.payload!!["id"]!!.jsonPrimitive.content }).containsExactly(expect.id)
            }
            if (key == RemoteKey.POWER || key == RemoteKey.POWER_OFF) {
                // A real TV would now go to standby; keep the fake "on" for the rest of the walk.
                tv.push(Ssap.POWER_STATE, buildJsonObject { put("state", "Active") })
                eventually { assertThat(c.powerState.value).isEqualTo(PowerState.ON) }
            }
        }
    }

    @Test
    fun `play-pause alternates pause and play`() = test {
        val c = connected()
        repeat(3) { c.sendKey(RemoteKey.PLAY_PAUSE) }
        assertThat(tv.uris().filter { it.startsWith("ssap://media.controls/") })
            .containsExactly(Ssap.PAUSE, Ssap.PLAY, Ssap.PAUSE).inOrder()
    }

    @Test
    fun `power key in standby wakes the screen instead of turning off`() = test {
        val c = connected()
        tv.push(Ssap.POWER_STATE, buildJsonObject { put("state", "Active Standby") })
        eventually { assertThat(c.powerState.value).isEqualTo(PowerState.STANDBY) }
        c.sendKey(RemoteKey.POWER)
        assertThat(tv.uris()).contains(Ssap.TURN_ON_SCREEN)
        assertThat(tv.uris()).doesNotContain(Ssap.TURN_OFF)
        assertThat(tv.requestsTo(Ssap.TURN_ON_SCREEN).single().payload!!["standbyMode"]).isEqualTo(JsonPrimitive("active"))
    }

    @Test
    fun `mute without known volume uses the MUTE button`() = test {
        tv.errors[Ssap.GET_VOLUME] = "500 no volume"
        val c = connected()
        delay(200)
        assertThat(c.volume.value).isNull()
        c.sendKey(RemoteKey.MUTE)
        eventually { assertThat(tv.pointerFrames).containsExactly(frame("MUTE")) }
    }
}
