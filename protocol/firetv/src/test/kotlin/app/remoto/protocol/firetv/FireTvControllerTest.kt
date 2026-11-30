package app.remoto.protocol.firetv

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
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class)
class FireTvControllerTest {
    private val connector = FakeAdbConnector()
    private val controllers = mutableListOf<FireTvController>()

    // ---- connection & pairing ------------------------------------------------------------------

    @Test
    fun `connect with an unknown key requires pairing without prompting on the TV`() = test {
        val controller = controller()

        assertThat(expectTvError { controller.connect() }).isEqualTo(TvError.PairingRequired)

        assertThat(controller.connectionState.value)
            .isEqualTo(ConnectionState.PairingRequired(PairingMethod.ACCEPT_ON_TV))
        assertThat(connector.promptsShown).isEqualTo(0)
    }

    @Test
    fun `accepting the prompt connects, and later sessions reuse the authorization`() = test {
        val controller = controller()

        assertThat(controller.startPairing()).isEqualTo(PairingMethod.ACCEPT_ON_TV)
        assertThat(controller.connectionState.value)
            .isEqualTo(ConnectionState.PairingRequired(PairingMethod.ACCEPT_ON_TV))
        assertThat(connector.promptsShown).isEqualTo(1)

        connector.answerPrompt(accept = true)
        controller.finishPairing("ignored")
        assertThat(controller.connectionState.value).isEqualTo(ConnectionState.Connected)

        controller.disconnect()
        val again = controller()
        again.connect()
        assertThat(again.connectionState.value).isEqualTo(ConnectionState.Connected)
        assertThat(connector.promptsShown).isEqualTo(1)
    }

    @Test
    fun `accepting on the TV connects even before finishPairing is called`() = test {
        val controller = controller()
        controller.startPairing()

        connector.answerPrompt(accept = true)
        runCurrent()

        assertThat(controller.connectionState.value).isEqualTo(ConnectionState.Connected)
        controller.finishPairing("") // no-op
        assertThat(controller.connectionState.value).isEqualTo(ConnectionState.Connected)
    }

    @Test
    fun `denying the prompt rejects pairing`() = test {
        val controller = controller()
        controller.startPairing()

        connector.answerPrompt(accept = false)

        assertThat(expectTvError { controller.finishPairing("") }).isEqualTo(TvError.PairingRejected)
        assertThat(controller.connectionState.value)
            .isEqualTo(ConnectionState.PairingRequired(PairingMethod.ACCEPT_ON_TV))
    }

    @Test
    fun `an unanswered prompt times out as rejected`() = test {
        val controller = controller(FireTvConfig(pairingTimeout = 30.seconds))
        controller.startPairing()

        assertThat(expectTvError { controller.finishPairing("") }).isEqualTo(TvError.PairingRejected)
        assertThat(currentTime).isAtLeast(30_000)
        // A new attempt prompts again.
        assertThat(controller.startPairing()).isEqualTo(PairingMethod.ACCEPT_ON_TV)
        assertThat(connector.promptsShown).isEqualTo(2)
    }

    @Test
    fun `finishPairing alone prompts and waits for the user`() = test {
        val controller = controller()
        val finishing = async { controller.finishPairing("") }
        runCurrent()
        assertThat(connector.promptsShown).isEqualTo(1)
        assertThat(controller.connectionState.value)
            .isEqualTo(ConnectionState.PairingRequired(PairingMethod.ACCEPT_ON_TV))

        connector.answerPrompt(accept = true)
        finishing.await()

        assertThat(controller.connectionState.value).isEqualTo(ConnectionState.Connected)
    }

    @Test
    fun `startPairing with an already trusted key connects directly`() = test {
        connector.authorized = true
        val controller = controller()

        assertThat(controller.startPairing()).isEqualTo(PairingMethod.NONE)

        assertThat(controller.connectionState.value).isEqualTo(ConnectionState.Connected)
        assertThat(connector.promptsShown).isEqualTo(0)
        controller.connect() // what the pairing screen does after NONE: stays connected on the same session
        assertThat(connector.sessions).hasSize(1)
    }

    @Test
    fun `disconnect abandons a pending pairing`() = test {
        val controller = controller()
        controller.startPairing()

        controller.disconnect()
        connector.answerPrompt(accept = true)
        runCurrent()

        assertThat(controller.connectionState.value).isEqualTo(ConnectionState.Disconnected)
        assertThat(connector.sessions).isEmpty()
    }

    @Test
    fun `a pairing wait abandoned by disconnect fails as rejected`() = test {
        val controller = controller()
        controller.startPairing()
        val finishing = async { runCatching { controller.finishPairing("") } }
        runCurrent()

        controller.disconnect()

        val error = (finishing.await().exceptionOrNull() as TvException).error
        assertThat(error).isEqualTo(TvError.PairingRejected)
    }

    @Test
    fun `closed ADB port is reported as adb_disabled`() = test {
        connector.connectError = TvError.Protocol(FireTvController.ERROR_ADB_DISABLED)
        val controller = controller()

        assertThat(expectTvError { controller.connect() })
            .isEqualTo(TvError.Protocol(FireTvController.ERROR_ADB_DISABLED))
        assertThat(controller.connectionState.value)
            .isEqualTo(ConnectionState.Failed(TvError.Protocol(FireTvController.ERROR_ADB_DISABLED)))
    }

    @Test
    fun `unreachable TV fails startPairing too`() = test {
        connector.connectError = TvError.Unreachable
        val controller = controller()

        assertThat(expectTvError { controller.startPairing() }).isEqualTo(TvError.Unreachable)
        assertThat(controller.connectionState.value).isEqualTo(ConnectionState.Failed(TvError.Unreachable))
    }

    @Test
    fun `uses port 5555 unless the device overrides it`() = test {
        connector.authorized = true
        controller().connect()
        assertThat(connector.lastAddress).isEqualTo(HOST to 5555)

        controller(device = DEVICE.copy(port = 5556)).connect()
        assertThat(connector.lastAddress).isEqualTo(HOST to 5556)
    }

    @Test
    fun `capabilities exclude volume state`() = test {
        val controller = controller()
        assertThat(controller.capabilities).containsExactly(
            TvCapability.KEYS, TvCapability.TEXT_INPUT, TvCapability.APP_LAUNCH, TvCapability.POWER_STATE,
        )
        assertThat(controller.volume.value).isNull()
    }

    // ---- keys ----------------------------------------------------------------------------------

    @Test
    fun `key press sends input keyevent with the Android key code`() = test {
        val controller = connected()

        controller.sendKey(RemoteKey.RIGHT)
        controller.sendKey(RemoteKey.HOME, KeyAction.DOWN)
        controller.sendKey(RemoteKey.HOME, KeyAction.UP)
        controller.sendKey(RemoteKey.VOLUME_UP)

        assertThat(connector.lastSession.userCommands).containsExactly(
            "input keyevent 22",
            "input keyevent --longpress 3",
            "input keyevent 24",
        ).inOrder()
    }

    @Test
    fun `presses queued behind a running command are coalesced in order`() = test {
        val controller = connected()
        runCurrent() // first power poll
        val session = connector.lastSession
        val gate = CompletableDeferred<Unit>()
        session.gate = gate

        val first = launch { controller.sendKey(RemoteKey.RIGHT) }
        runCurrent()
        val queued = listOf(
            RemoteKey.RIGHT to KeyAction.PRESS,
            RemoteKey.RIGHT to KeyAction.PRESS,
            RemoteKey.OK to KeyAction.PRESS,
            RemoteKey.HOME to KeyAction.DOWN,
            RemoteKey.LEFT to KeyAction.PRESS,
        ).map { (key, action) -> launch { controller.sendKey(key, action) }.also { runCurrent() } }
        gate.complete(Unit)
        (queued + first).forEach { it.join() }

        assertThat(session.userCommands).containsExactly(
            "input keyevent 22",
            "input keyevent 22 22 23",
            "input keyevent --longpress 3",
            "input keyevent 21",
        ).inOrder()
    }

    @Test
    fun `a command the TV never finishes times out`() = test {
        val controller = controller(FireTvConfig(commandTimeout = 5.seconds))
        connector.authorized = true
        controller.connect()
        runCurrent()
        connector.lastSession.gate = CompletableDeferred()

        assertThat(expectTvError { controller.sendKey(RemoteKey.OK) }).isEqualTo(TvError.Timeout)
    }

    @Test
    fun `keys fail fast when not connected`() = test {
        val controller = controller()
        assertThat(expectTvError { controller.sendKey(RemoteKey.OK) }).isEqualTo(TvError.Unreachable)
        runCatching { controller.connect() }
        assertThat(expectTvError { controller.sendKey(RemoteKey.OK) }).isEqualTo(TvError.PairingRequired)
    }

    // ---- text & apps ---------------------------------------------------------------------------

    @Test
    fun `text is typed with escaped input text`() = test {
        val controller = connected()

        controller.sendText("it's a test")
        controller.sendText("😀") // nothing typeable: no command

        assertThat(connector.lastSession.userCommands).containsExactly("input text 'it'\\''s%sa%stest'")
    }

    @Test
    fun `launching an app runs the launch script for its Fire TV packages`() = test {
        connector.responder = { if (it.startsWith("for p in")) "${ShellCommands.LAUNCHED_MARKER}\n" else "" }
        val controller = connected()

        controller.launchApp(KnownApp.PRIME_VIDEO)

        assertThat(connector.lastSession.userCommands)
            .containsExactly(ShellCommands.launchApp(KnownApp.PRIME_VIDEO.fireTvPackages))
    }

    @Test
    fun `launching an app that is not installed fails with a protocol error`() = test {
        connector.responder = { if (it.startsWith("for p in")) "remoto:not_installed\n" else "" }
        val controller = connected()

        val error = expectTvError { controller.launchApp(KnownApp.RAIPLAY) }

        assertThat(error).isInstanceOf(TvError.Protocol::class.java)
        assertThat(controller.connectionState.value).isEqualTo(ConnectionState.Connected)
    }

    // ---- power ---------------------------------------------------------------------------------

    @Test
    fun `power state is polled while connected`() = test {
        var wakefulness = "Asleep"
        connector.responder = { if (it.startsWith("dumpsys power")) "mWakefulness=$wakefulness" else "" }
        val controller = connected()
        runCurrent()
        assertThat(controller.powerState.value).isEqualTo(PowerState.STANDBY)

        wakefulness = "Awake"
        advanceTimeBy(10.seconds.inWholeMilliseconds + 1)
        assertThat(controller.powerState.value).isEqualTo(PowerState.ON)
    }

    @Test
    fun `power keys trigger a quick power refresh`() = test {
        var wakefulness = "Awake"
        connector.responder = { if (it.startsWith("dumpsys power")) "mWakefulness=$wakefulness" else "" }
        val controller = connected()
        runCurrent()

        controller.sendKey(RemoteKey.POWER)
        wakefulness = "Asleep"
        advanceTimeBy(2_000)

        assertThat(controller.powerState.value).isEqualTo(PowerState.STANDBY)
        assertThat(connector.lastSession.commands.count { it.startsWith("dumpsys power") }).isEqualTo(2)
    }

    // ---- failures ------------------------------------------------------------------------------

    @Test
    fun `a failed key command marks the connection lost`() = test {
        val controller = connected()
        runCurrent()

        connector.lastSession.drop()

        assertThat(expectTvError { controller.sendKey(RemoteKey.OK) }).isEqualTo(TvError.Unreachable)
        assertThat(controller.connectionState.value).isEqualTo(ConnectionState.Failed(TvError.Unreachable))
        assertThat(controller.powerState.value).isEqualTo(PowerState.UNKNOWN)
        assertThat(expectTvError { controller.sendKey(RemoteKey.OK) }).isEqualTo(TvError.Unreachable)
    }

    @Test
    fun `a failed poll marks the connection lost`() = test {
        val controller = connected()
        runCurrent()
        assertThat(controller.powerState.value).isEqualTo(PowerState.ON)

        connector.lastSession.drop()
        advanceTimeBy(10.seconds.inWholeMilliseconds + 1)

        assertThat(controller.connectionState.value).isEqualTo(ConnectionState.Failed(TvError.Unreachable))
        assertThat(controller.powerState.value).isEqualTo(PowerState.UNKNOWN)
    }

    @Test
    fun `reconnecting after a loss opens a fresh session`() = test {
        val controller = connected()
        runCurrent()
        connector.lastSession.drop()
        runCatching { controller.sendKey(RemoteKey.OK) }

        controller.connect()
        controller.sendKey(RemoteKey.BACK)

        assertThat(connector.sessions).hasSize(2)
        assertThat(connector.lastSession.userCommands).containsExactly("input keyevent 4")
    }

    @Test
    fun `disconnect closes the session`() = test {
        val controller = connected()

        controller.disconnect()

        assertThat(controller.connectionState.value).isEqualTo(ConnectionState.Disconnected)
        assertThat(connector.lastSession.closed).isTrue()
        assertThat(expectTvError { controller.sendKey(RemoteKey.OK) }).isEqualTo(TvError.Unreachable)
    }

    @Test
    fun `factory creates Fire TV controllers`() {
        val factory = FireTvControllerFactory(InMemoryCredentialStore())
        assertThat(factory.protocol).isEqualTo(TvProtocol.FIRE_TV)
        val controller = factory.create(DEVICE)
        assertThat(controller.device).isEqualTo(DEVICE)
        assertThat(controller.connectionState.value).isEqualTo(ConnectionState.Disconnected)
    }

    // ---- helpers -------------------------------------------------------------------------------

    private fun test(block: suspend TestScope.() -> Unit) = runTest {
        try {
            block()
        } finally {
            controllers.forEach { it.disconnect() }
        }
    }

    private fun TestScope.controller(
        config: FireTvConfig = FireTvConfig(),
        device: TvDevice = DEVICE,
    ): FireTvController =
        FireTvController(device, keyStore, connector, config, StandardTestDispatcher(testScheduler))
            .also { controllers += it }

    private suspend fun TestScope.connected(): FireTvController {
        connector.authorized = true
        return controller().also { it.connect() }
    }

    private suspend fun expectTvError(block: suspend () -> Unit): TvError {
        try {
            block()
        } catch (e: TvException) {
            return e.error
        }
        throw AssertionError("Expected a TvException")
    }

    private companion object {
        const val HOST = "192.168.1.50"
        val DEVICE = TvDevice(id = "fire-1", name = "Fire TV", host = HOST, protocol = TvProtocol.FIRE_TV)

        /** RSA key generation is slow: one key for all tests. */
        val keyStore = AdbKeyStore(InMemoryCredentialStore())
    }
}
