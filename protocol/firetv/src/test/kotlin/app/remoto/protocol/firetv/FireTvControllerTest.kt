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

    // ---- pointer -------------------------------------------------------------------------------

    @Test
    fun `pointer without a mouse device - virtual cursor clamped to wm size, click is input mouse tap`() = test {
        connector.responder = { command ->
            when {
                command == PointerCommands.SCREEN_SIZE -> "Physical size: 1920x1080\nOverride size: 1280x720\n"
                command.startsWith("dumpsys power") -> "  mWakefulness=Awake\n"
                else -> ""
            }
        }
        val controller = connected()
        controller.movePointer(100, 50)
        controller.movePointer(1_000, 0)
        controller.pointerClick()
        controller.scroll(0, 90)
        advanceTimeBy(1_000)

        val path = controller.pointerPath() as PointerPath.Injected
        assertThat(path.cursor.x to path.cursor.y).isEqualTo(1279 to 410)
        val pointerCommands = connector.lastSession.userCommands.filter { it.startsWith("input") }
        assertThat(pointerCommands).containsExactly(
            "input mouse tap 1279 410",
            "input touchscreen swipe 1279 410 1279 320 150",
        ).inOrder()
    }

    @Test
    fun `pointer with a writable mouse device - sendevent moves coalesced, click and wheel`() = test {
        connector.responder = { command ->
            when {
                command == Getevent.COMMAND -> MOUSE_GETEVENT
                command == PointerCommands.writableProbe(MOUSE) -> PointerCommands.WRITABLE_MARKER + "\n"
                command.startsWith("dumpsys power") -> "  mWakefulness=Awake\n"
                else -> ""
            }
        }
        val controller = connected()
        repeat(5) { controller.movePointer(2, -1) }
        advanceTimeBy(50)
        controller.movePointer(1, 0)
        controller.pointerClick()
        controller.scroll(0, 80)
        advanceTimeBy(1_000)

        assertThat(controller.pointerPath()).isEqualTo(PointerPath.RawMouse(MOUSE))
        val sent = connector.lastSession.userCommands.filter { it.startsWith("sendevent") }
        assertThat(sent).containsExactly(
            "sendevent $MOUSE 2 0 10;sendevent $MOUSE 2 1 -5;sendevent $MOUSE 0 0 0",
            "sendevent $MOUSE 2 0 1;sendevent $MOUSE 0 0 0",
            PointerCommands.rawClick(MOUSE),
            "sendevent $MOUSE 2 8 -2;sendevent $MOUSE 0 0 0",
        ).inOrder()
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

    // ---- fast path: persistent shell & sendevent -----------------------------------------------

    @Test
    fun `keys go through one persistent shell, not one ADB stream each`() = test {
        val controller = connected()

        repeat(5) { controller.sendKey(RemoteKey.DOWN) }

        val session = connector.lastSession
        assertThat(session.streams).hasSize(1)
        assertThat(session.streams.single().service).isEqualTo("shell:sh")
        assertThat(session.streamLines.filterNot { FakeAdbSession.isInternal(it) }).hasSize(5)
        assertThat(session.shellCommands.filterNot { FakeAdbSession.isInternal(it) }).isEmpty()
        assertThat(controller.inputPath.value)
            .isEqualTo("input keyevent (persistent shell): no input device with D-pad keys")
    }

    @Test
    fun `with a writable remote, keys are injected with sendevent through its key layout`() = test {
        val controller = rawConnected()

        controller.sendKey(RemoteKey.RIGHT)
        controller.sendKey(RemoteKey.OK)
        controller.sendKey(RemoteKey.RED) // not on the remote: input keyevent
        controller.sendKey(RemoteKey.POWER) // power keys always use input keyevent

        assertThat(connector.lastSession.userCommands).containsExactly(
            RawKeyCommands.press(REMOTE, 106, 22),
            RawKeyCommands.press(REMOTE, 353, 23),
            "input keyevent 183",
            "input keyevent 26",
        ).inOrder()
        assertThat(controller.inputPath.value).isEqualTo(
            "sendevent $REMOTE \"Amazon Fire TV Remote\" via ${InputSamples.REMOTE_LAYOUT} " +
                "(15 keys, others via input keyevent)",
        )
    }

    @Test
    fun `the probe lists devices once and checks the ranked candidates in one command`() = test {
        rawConnected()
        runCurrent()

        val probes = connector.lastSession.shellCommands.filter { it.startsWith("echo ${InputProbe.DEVICE_MARKER}") }
        assertThat(connector.lastSession.shellCommands.count { it == Getevent.COMMAND }).isEqualTo(1)
        val script = probes.single()
        assertThat(script.indexOf(REMOTE)).isLessThan(script.indexOf(InputSamples.KEYBOARD))
        assertThat(script).contains("/dev/input/event6") // the air mouse, ranked last
        assertThat(script).doesNotContain("/dev/input/event0") // touch panel: no D-pad
    }

    @Test
    fun `queued raw and fallback presses are coalesced in order`() = test {
        val controller = rawConnected()
        runCurrent()
        val session = connector.lastSession
        val gate = CompletableDeferred<Unit>()
        session.gate = gate
        val first = launch { controller.sendKey(RemoteKey.UP) }
        runCurrent()
        val queued = listOf(RemoteKey.RIGHT, RemoteKey.RED, RemoteKey.GREEN, RemoteKey.LEFT)
            .map { launch { controller.sendKey(it) }.also { runCurrent() } }
        gate.complete(Unit)
        (queued + first).forEach { it.join() }

        assertThat(session.userCommands).containsExactly(
            RawKeyCommands.press(REMOTE, 103, 19),
            RawKeyCommands.press(REMOTE, 106, 22),
            "input keyevent 183 184",
            RawKeyCommands.press(REMOTE, 105, 21),
        ).inOrder()
    }

    @Test
    fun `DOWN and UP become a real hold, and UP without a raw DOWN sends nothing`() = test {
        val controller = rawConnected()

        controller.sendKey(RemoteKey.HOME, KeyAction.DOWN)
        controller.sendKey(RemoteKey.HOME, KeyAction.UP)
        controller.sendKey(RemoteKey.HOME, KeyAction.UP) // already released
        controller.sendKey(RemoteKey.RED, KeyAction.DOWN) // fallback: long press, nothing to release
        controller.sendKey(RemoteKey.RED, KeyAction.UP)

        assertThat(connector.lastSession.userCommands).containsExactly(
            RawKeyCommands.hold(REMOTE, 102, 3),
            RawKeyCommands.release(REMOTE, 102),
            "input keyevent --longpress 183",
        ).inOrder()
    }

    @Test
    fun `disconnect releases held keys before closing`() = test {
        val controller = rawConnected()
        controller.sendKey(RemoteKey.UP, KeyAction.DOWN)
        controller.sendKey(RemoteKey.DOWN, KeyAction.DOWN)
        val session = connector.lastSession

        controller.disconnect()

        assertThat(session.userCommands.drop(2))
            .containsExactly(RawKeyCommands.release(REMOTE, 103), RawKeyCommands.release(REMOTE, 108))
        assertThat(session.closed).isTrue()
        assertThat(controller.inputPath.value).isNull()
    }

    @Test
    fun `a device that is not writable falls back to input keyevent`() = test {
        connector.responder = rawResponder(InputSamples.PROBE_OUTPUT.replace("remoto:writable\n", ""))
        val controller = connected()

        controller.sendKey(RemoteKey.RIGHT)

        assertThat(connector.lastSession.userCommands).containsExactly("input keyevent 22")
        assertThat(controller.inputPath.value)
            .isEqualTo("input keyevent (persistent shell): no writable input device with a D-pad layout")
    }

    @Test
    fun `a failing probe falls back to input keyevent`() = test {
        connector.responder = { command ->
            when {
                command == Getevent.COMMAND -> "/system/bin/sh: getevent: inaccessible or not found\n"
                command.startsWith("dumpsys power") -> "mWakefulness=Awake"
                else -> ""
            }
        }
        val controller = connected()

        controller.sendKey(RemoteKey.OK)

        assertThat(connector.lastSession.userCommands).containsExactly("input keyevent 23")
    }

    @Test
    fun `a sendevent failure on the TV switches to input keyevent and probes again`() = test {
        val controller = rawConnected()
        val session = connector.lastSession
        connector.shellResponder = { line ->
            if (line.startsWith("sendevent")) "could not open $REMOTE, No such device\n${RawKeyCommands.RAW_FAILED}\n" else ""
        }

        controller.sendKey(RemoteKey.UP) // the line itself ran `input keyevent` on the TV
        runCurrent()
        assertThat(controller.inputPath.value).startsWith("input keyevent")
        controller.sendKey(RemoteKey.UP)
        assertThat(session.userCommands.last()).isEqualTo("input keyevent 19")

        connector.shellResponder = { "" }
        advanceTimeBy(2_000)
        assertThat(session.shellCommands.count { it == Getevent.COMMAND }).isEqualTo(2)
        assertThat(controller.inputPath.value).startsWith("sendevent $REMOTE")
    }

    @Test
    fun `a dead persistent shell is reopened and the key still goes through`() = test {
        val controller = connected()
        controller.sendKey(RemoteKey.UP)
        val session = connector.lastSession
        session.streams.single().kill()

        controller.sendKey(RemoteKey.DOWN)

        assertThat(session.streams).hasSize(2)
        assertThat(session.userCommands).containsExactly("input keyevent 19", "input keyevent 20").inOrder()
        assertThat(controller.connectionState.value).isEqualTo(ConnectionState.Connected)
    }

    @Test
    fun `when the TV refuses a persistent shell, commands run one-shot`() = test {
        connector.refuseStreams = true
        val controller = connected()

        controller.sendKey(RemoteKey.UP)
        controller.sendText("hi")

        assertThat(connector.lastSession.shellCommands.filterNot { FakeAdbSession.isInternal(it) })
            .containsExactly("input keyevent 19", "input text 'hi'").inOrder()
        assertThat(controller.inputPath.value).startsWith("input keyevent (one-shot shell)")
    }

    @Test
    fun `app launch runs after what the persistent shell has queued`() = test {
        connector.responder = { if (it.startsWith("for p in")) "${ShellCommands.LAUNCHED_MARKER}\n" else "" }
        val controller = connected()

        controller.sendKey(RemoteKey.HOME)
        controller.launchApp(KnownApp.NETFLIX)

        val commands = connector.lastSession.commands.filterNot { it.startsWith("dumpsys") || it == Getevent.COMMAND }
        assertThat(commands).containsExactly(
            "input keyevent 3",
            "echo ${PersistentShell.SYNC_PREFIX}1",
            ShellCommands.launchApp(KnownApp.NETFLIX.fireTvPackages),
        ).inOrder()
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

    private suspend fun TestScope.rawConnected(): FireTvController {
        connector.responder = rawResponder(InputSamples.PROBE_OUTPUT)
        return connected()
    }

    private fun rawResponder(probeOutput: String): (String) -> String = { command ->
        when {
            command == Getevent.COMMAND -> InputSamples.GETEVENT_I
            command.startsWith("echo ${InputProbe.DEVICE_MARKER}") -> probeOutput
            command.startsWith("dumpsys power") -> "  mWakefulness=Awake\n"
            else -> ""
        }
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
        const val REMOTE = InputSamples.REMOTE
        const val MOUSE = "/dev/input/event7"
        val MOUSE_GETEVENT = """
            add device 1: $MOUSE
              bus:      0005
              vendor    046d
              product   b012
              version   0001
              name:     "BT Mouse"
              location: ""
              id:       ""
              version:  1.0.1
              events:
                KEY (0001): 0110  0111  0112
                REL (0002): 0000  0001  0008
              input props:
                <none>
        """.trimIndent()
        val DEVICE = TvDevice(id = "fire-1", name = "Fire TV", host = HOST, protocol = TvProtocol.FIRE_TV)

        /** RSA key generation is slow: one key for all tests. */
        val keyStore = AdbKeyStore(InMemoryCredentialStore())
    }
}
