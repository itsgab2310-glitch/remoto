package app.remoto.protocol.androidtv

import app.cash.turbine.test
import app.remoto.core.model.ConnectionState
import app.remoto.core.model.KeyAction
import app.remoto.core.model.KnownApp
import app.remoto.core.model.PairingMethod
import app.remoto.core.model.PowerState
import app.remoto.core.model.RemoteKey
import app.remoto.core.model.TvController
import app.remoto.core.model.TvDevice
import app.remoto.core.model.TvError
import app.remoto.core.model.TvException
import app.remoto.core.model.TvProtocol
import app.remoto.core.model.VolumeState
import app.remoto.protocol.androidtv.FakeAndroidTvServer.Companion.toHex
import app.remoto.protocol.androidtv.proto.remote.RemoteDirection
import app.remoto.protocol.androidtv.proto.remote.RemoteMessage
import app.remoto.protocol.androidtv.proto.remote.RemotePingRequest
import app.remoto.protocol.androidtv.proto.remote.RemoteStart
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Test
import java.net.ServerSocket
import java.util.concurrent.TimeUnit
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

class AndroidTvRemoteControllerTest {
    private val credentials = InMemoryCredentialStore()
    private val servers = mutableListOf<FakeAndroidTvServer>()
    private val controllers = mutableListOf<TvController>()

    @After
    fun tearDown() = runTest {
        controllers.forEach { it.disconnect() }
        servers.forEach { it.close() }
    }

    @Test
    fun `connect when not paired moves to PairingRequired`() = test {
        val controller = controllerFor(server())

        val error = expectTvError { controller.connect() }

        assertThat(error).isEqualTo(TvError.PairingRequired)
        assertThat(controller.connectionState.value).isEqualTo(ConnectionState.PairingRequired(PairingMethod.CODE_ON_TV))
    }

    @Test
    fun `pairing happy path connects and pins the TV certificate`() = test {
        val server = server()
        val controller = controllerFor(server)

        assertThat(controller.startPairing()).isEqualTo(PairingMethod.CODE_ON_TV)
        assertThat(controller.connectionState.value).isEqualTo(ConnectionState.PairingRequired(PairingMethod.CODE_ON_TV))
        controller.finishPairing(server.awaitCode())

        assertThat(controller.connectionState.value).isEqualTo(ConnectionState.Connected)
        assertThat(credentials.get(CredentialKeys.deviceScope(DEVICE_ID), CredentialKeys.SERVER_FINGERPRINT)?.decodeToString())
            .isEqualTo(server.fingerprint)
        val configure = server.clientConfigures.poll(5, TimeUnit.SECONDS)!!
        assertThat(configure.code1).isEqualTo(0b10_0110_0111 and server.features)
        assertThat(configure.deviceInfo.packageName).isEqualTo("app.remoto")
        assertThat(server.clientSetActive.poll(5, TimeUnit.SECONDS)!!.active).isEqualTo(configure.code1)

        // A later session (e.g. after an app restart) reuses the pairing.
        controller.disconnect()
        assertThat(controller.connectionState.value).isEqualTo(ConnectionState.Disconnected)
        val again = controllerFor(server)
        again.connect()
        assertThat(again.connectionState.value).isEqualTo(ConnectionState.Connected)
    }

    @Test
    fun `mistyped code is rejected locally and the right code still works`() = test {
        val server = server()
        val controller = controllerFor(server)
        controller.startPairing()
        val code = server.awaitCode()
        val badChecksum = "%02X".format(code.take(2).toInt(16) xor 0xFF) + code.drop(2)

        assertThat(expectTvError { controller.finishPairing(badChecksum) }).isEqualTo(TvError.PairingRejected)
        assertThat(server.authorizedClients).isEmpty()

        controller.finishPairing(code)
        assertThat(controller.connectionState.value).isEqualTo(ConnectionState.Connected)
    }

    @Test
    fun `code rejected by the TV fails with PairingRejected`() = test {
        val server = server()
        val controller = controllerFor(server)
        controller.startPairing()
        val code = server.awaitCode()

        // Craft a different code whose checksum is consistent, so only the TV can tell it is wrong.
        val clientKey = ClientIdentity.decode(
            credentials.get(CredentialKeys.SCOPE, CredentialKeys.CLIENT_CERT)!!,
            credentials.get(CredentialKeys.SCOPE, CredentialKeys.CLIENT_KEY)!!,
        ).publicKey
        val wrongNonce = byteArrayOf(code.substring(2, 4).toInt(16).toByte(), (code.substring(4).toInt(16) xor 1).toByte())
        val checksum = FakeAndroidTvServer.independentSecret(clientKey, server.publicKey, wrongNonce)[0]
        val wrongCode = (byteArrayOf(checksum) + wrongNonce).toHex()

        assertThat(expectTvError { controller.finishPairing(wrongCode) }).isEqualTo(TvError.PairingRejected)
        assertThat(server.authorizedClients).isEmpty()
        assertThat(expectTvError { controller.connect() }).isEqualTo(TvError.PairingRequired)
    }

    @Test
    fun `finishPairing without startPairing is rejected`() = test {
        val controller = controllerFor(server())
        assertThat(expectTvError { controller.finishPairing("ABCDEF") }).isEqualTo(TvError.PairingRejected)
    }

    @Test
    fun `TV that no longer knows our certificate requires pairing`() = test {
        val server = server()
        credentials.put(CredentialKeys.deviceScope(DEVICE_ID), CredentialKeys.SERVER_FINGERPRINT, server.fingerprint.encodeToByteArray())
        val controller = controllerFor(server)

        assertThat(expectTvError { controller.connect() }).isEqualTo(TvError.PairingRequired)
        assertThat(controller.connectionState.value).isEqualTo(ConnectionState.PairingRequired(PairingMethod.CODE_ON_TV))
    }

    @Test
    fun `changed TV certificate requires pairing`() = test {
        val original = server()
        pair(original)
        // Same TV address, new certificate (factory reset, or someone impersonating the TV).
        val impostor = server(authorizedClients = original.authorizedClients)
        val controller = controllerFor(impostor)

        assertThat(expectTvError { controller.connect() }).isEqualTo(TvError.PairingRequired)
        assertThat(controller.connectionState.value).isEqualTo(ConnectionState.PairingRequired(PairingMethod.CODE_ON_TV))
        assertThat(impostor.clientConfigures).isEmpty()
    }

    @Test
    fun `key presses map to key codes and directions`() = test {
        val server = server()
        val controller = pair(server)

        controller.sendKey(RemoteKey.OK)
        controller.sendKey(RemoteKey.VOLUME_UP, KeyAction.DOWN)
        controller.sendKey(RemoteKey.VOLUME_UP, KeyAction.UP)
        controller.powerOn()

        val injects = List(4) { server.awaitReceived().remoteKeyInject }.map { it.keyCode to it.direction }
        assertThat(injects).containsExactly(
            23 to RemoteDirection.SHORT,
            24 to RemoteDirection.START_LONG,
            24 to RemoteDirection.END_LONG,
            224 to RemoteDirection.SHORT,
        ).inOrder()
    }

    @Test
    fun `text is sent as an IME batch edit with the TV's counters`() = test {
        val server = server().apply { imeCounters = 5 to 7 }
        val controller = pair(server)

        controller.sendText("hello")

        val edit = server.awaitReceived().remoteImeBatchEdit
        assertThat(edit.imeCounter).isEqualTo(5)
        assertThat(edit.fieldCounter).isEqualTo(7)
        val info = edit.editInfoList.single()
        assertThat(info.insert).isEqualTo(1)
        assertThat(info.textFieldStatus.value).isEqualTo("hello")
        assertThat(info.textFieldStatus.start).isEqualTo(5)
        assertThat(info.textFieldStatus.end).isEqualTo(5)
    }

    @Test
    fun `app launch sends the app link`() = test {
        val server = server()
        val controller = pair(server)

        controller.launchApp(KnownApp.NETFLIX)

        assertThat(server.awaitReceived().remoteAppLinkLaunchRequest.appLink).isEqualTo("https://www.netflix.com/title")
    }

    @Test
    fun `volume reports from the TV update the volume flow and setVolume is sent`() = test {
        val server = server()
        val controller = pair(server)

        controller.volume.test {
            assertThat(awaitItem()).isEqualTo(VolumeState(level = 10, max = 100, muted = false))
            server.send(RemoteMessage.newBuilder().setRemoteSetVolumeLevel(FakeAndroidTvServer.volumeLevel(12, 100, true)).build())
            assertThat(awaitItem()).isEqualTo(VolumeState(level = 12, max = 100, muted = true))
        }

        controller.setVolume(150)
        val request = server.awaitReceived().remoteSetVolumeLevel
        assertThat(request.volumeLevel).isEqualTo(100) // clamped to the TV's maximum
        assertThat(request.playerModel).isEqualTo("BRAVIA")
    }

    @Test
    fun `remote_start updates the power state`() = test {
        val server = server().apply { initialStarted = false }
        val controller = pair(server)

        controller.powerState.test {
            assertThat(awaitItem()).isEqualTo(PowerState.STANDBY)
            server.send(RemoteMessage.newBuilder().setRemoteStart(RemoteStart.newBuilder().setStarted(true)).build())
            assertThat(awaitItem()).isEqualTo(PowerState.ON)
        }
    }

    @Test
    fun `pings are answered`() = test {
        val server = server()
        pair(server)

        server.send(RemoteMessage.newBuilder().setRemotePingRequest(RemotePingRequest.newBuilder().setVal1(42).setVal2(1)).build())

        assertThat(server.pongs.poll(5, TimeUnit.SECONDS)).isEqualTo(42)
    }

    @Test
    fun `server disconnect moves to Failed Unreachable`() = test {
        val server = server()
        val controller = pair(server)

        server.dropRemoteClients()

        assertThat(controller.connectionState.awaitValue { it is ConnectionState.Failed })
            .isEqualTo(ConnectionState.Failed(TvError.Unreachable))
        assertThat(controller.powerState.value).isEqualTo(PowerState.UNKNOWN)
        assertThat(controller.volume.value).isNull()
        assertThat(expectTvError { controller.sendKey(RemoteKey.HOME) }).isEqualTo(TvError.Unreachable)

        // Reconnecting works once the TV is back.
        controller.connect()
        assertThat(controller.connectionState.value).isEqualTo(ConnectionState.Connected)
    }

    @Test
    fun `silent connection is detected as dead`() = test {
        val server = server()
        val controller = pair(server, idleTimeout = 1.seconds) // The fake TV never pings on its own.

        assertThat(controller.connectionState.awaitValue { it is ConnectionState.Failed })
            .isEqualTo(ConnectionState.Failed(TvError.Timeout))
    }

    @Test
    fun `unreachable TV fails with Unreachable`() = test {
        val closedPort = ServerSocket(0).use { it.localPort }
        credentials.put(CredentialKeys.deviceScope(DEVICE_ID), CredentialKeys.SERVER_FINGERPRINT, "00".encodeToByteArray())
        val controller = controller(port = closedPort, pairingPort = closedPort)

        assertThat(expectTvError { controller.connect() }).isEqualTo(TvError.Unreachable)
        assertThat(controller.connectionState.value).isEqualTo(ConnectionState.Failed(TvError.Unreachable))
        assertThat(expectTvError { controller.startPairing() }).isEqualTo(TvError.Unreachable)
    }

    private fun test(body: suspend TestScope.() -> Unit) = runTest(timeout = 60.seconds) { body() }

    private fun server(authorizedClients: MutableSet<String>? = null): FakeAndroidTvServer =
        (authorizedClients?.let(::FakeAndroidTvServer) ?: FakeAndroidTvServer()).also(servers::add)

    private fun controllerFor(server: FakeAndroidTvServer, idleTimeout: Duration = 16.seconds) =
        controller(server.remotePort, server.pairingPort, idleTimeout)

    private fun controller(port: Int, pairingPort: Int, idleTimeout: Duration = 16.seconds): TvController {
        val config = AndroidTvRemoteConfig(pairingPort = pairingPort, handshakeTimeout = 5.seconds, idleTimeout = idleTimeout)
        val device = TvDevice(id = DEVICE_ID, name = "Bravia", host = "127.0.0.1", protocol = TvProtocol.ANDROID_TV_REMOTE_V2, port = port)
        return AndroidTvRemoteControllerFactory(credentials, config, Dispatchers.IO).create(device).also(controllers::add)
    }

    private suspend fun pair(server: FakeAndroidTvServer, idleTimeout: Duration = 16.seconds): TvController {
        val controller = controllerFor(server, idleTimeout)
        controller.startPairing()
        controller.finishPairing(server.awaitCode())
        return controller
    }

    private fun FakeAndroidTvServer.awaitCode(): String = checkNotNull(pairingCodes.poll(5, TimeUnit.SECONDS)) { "No code shown" }

    private suspend fun expectTvError(block: suspend () -> Unit): TvError {
        try {
            block()
        } catch (e: TvException) {
            return e.error
        }
        throw AssertionError("Expected a TvException")
    }

    /** Waits in real time: the controller's IO runs on real threads, not on the test scheduler. */
    private suspend fun <T> StateFlow<T>.awaitValue(predicate: (T) -> Boolean): T =
        withContext(Dispatchers.Default) { withTimeout(5.seconds) { first(predicate) } }

    private companion object {
        const val DEVICE_ID = "tv-1"
    }
}

