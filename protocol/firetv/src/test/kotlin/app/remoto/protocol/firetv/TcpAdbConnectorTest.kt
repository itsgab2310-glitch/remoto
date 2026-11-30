package app.remoto.protocol.firetv

import app.remoto.core.model.ConnectionState
import app.remoto.core.model.KnownApp
import app.remoto.core.model.PairingMethod
import app.remoto.core.model.PowerState
import app.remoto.core.model.RemoteKey
import app.remoto.core.model.TvDevice
import app.remoto.core.model.TvError
import app.remoto.core.model.TvException
import app.remoto.core.model.TvProtocol
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.TimeUnit
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** The real TCP client against [FakeAdbServer]: handshake, authorization, shell streams and failure modes. */
class TcpAdbConnectorTest {
    private val server = FakeAdbServer()
    private val connector = TcpAdbConnector(
        ioDispatcher = Dispatchers.IO,
        connectTimeout = 2.seconds,
        handshakeTimeout = 2.seconds,
        commandTimeout = 2.seconds,
    )
    private val sessions = mutableListOf<AdbSession>()

    @After
    fun tearDown() {
        sessions.forEach { it.close() }
        server.close()
    }

    @Test
    fun `trusted key connects and runs shell commands`() = io {
        server.trustedKeys += KEY.publicKeyText
        server.responder = { command -> if (command == "echo hi") "hi\n" else "" }

        val session = connect(promptTimeout = null)

        assertThat(session.shell("echo hi")).isEqualTo("hi\n")
        assertThat(session.shell("input keyevent 22")).isEmpty()
        assertThat(server.commands.toList()).containsExactly("echo hi", "input keyevent 22").inOrder()
        assertThat(server.prompts).isEmpty()
    }

    @Test
    fun `large output spanning several packets is reassembled`() = io {
        server.trustedKeys += KEY.publicKeyText
        val big = (1..2_000).joinToString("\n") { "line $it è" }
        server.responder = { big }

        assertThat(connect(promptTimeout = null).shell("dumpsys power")).isEqualTo(big)
    }

    @Test
    fun `unknown key without prompt fails with PairingRequired and shows nothing on the TV`() = io {
        assertThat(expectTvError { connect(promptTimeout = null) }).isEqualTo(TvError.PairingRequired)
        assertThat(server.prompts).isEmpty()
    }

    @Test
    fun `unknown key with prompt sends the public key and connects once accepted`() = io {
        var prompted = false

        val session = connect(promptTimeout = 5.seconds) { prompted = true }

        assertThat(prompted).isTrue()
        assertThat(server.prompts.poll()).isEqualTo(KEY.publicKeyText)
        assertThat(session.shell("true")).isEmpty()
        // "Always allow" was ticked: the next connection needs no prompt.
        connect(promptTimeout = null)
        assertThat(server.prompts).isEmpty()
    }

    @Test
    fun `denied prompt is a rejection`() = io {
        server.promptAnswer = FakeAdbServer.PromptAnswer.DENY
        assertThat(expectTvError { connect(promptTimeout = 5.seconds) }).isEqualTo(TvError.PairingRejected)
    }

    @Test
    fun `unanswered prompt times out as a rejection`() = io {
        server.promptAnswer = FakeAdbServer.PromptAnswer.IGNORE
        val started = System.nanoTime()

        assertThat(expectTvError { connect(promptTimeout = 300.milliseconds) }).isEqualTo(TvError.PairingRejected)

        assertThat(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started)).isLessThan(2_000)
    }

    @Test
    fun `cancelling a pending prompt closes the socket promptly`() = io {
        server.promptAnswer = FakeAdbServer.PromptAnswer.IGNORE
        val pending = CoroutineScope(Dispatchers.IO).async { connect(promptTimeout = 60.seconds) }
        server.prompts.poll(2, TimeUnit.SECONDS)!!

        withTimeout(2.seconds) { pending.cancel(); pending.join() }
        assertThat(pending.isCancelled).isTrue()
    }

    @Test
    fun `closed port is reported as ADB disabled`() = io {
        val port = ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { it.localPort }

        val error = expectTvError { connector.connect("127.0.0.1", port, KEY, promptTimeout = null) }

        assertThat(error).isEqualTo(TvError.Protocol(FireTvController.ERROR_ADB_DISABLED))
    }

    @Test
    fun `TLS-only adbd is reported as unsupported`() = io {
        server.requireTls = true
        assertThat(expectTvError { connect(promptTimeout = null) })
            .isEqualTo(TvError.Protocol(FireTvController.ERROR_ADB_TLS))
    }

    @Test
    fun `dropped connection makes commands fail as unreachable`() = io {
        server.trustedKeys += KEY.publicKeyText
        val session = connect(promptTimeout = null)
        assertThat(session.shell("true")).isEmpty()

        server.responder = { null }
        assertThat(expectTvError { session.shell("true") }).isEqualTo(TvError.Unreachable)
        assertThat(expectTvError { session.shell("true") }).isEqualTo(TvError.Unreachable)
    }

    @Test
    fun `silent TV makes commands time out as unreachable`() = io {
        server.trustedKeys += KEY.publicKeyText
        server.responder = { Thread.sleep(5_000); "" }
        val session = connect(promptTimeout = null)

        assertThat(expectTvError { session.shell("true") }).isEqualTo(TvError.Unreachable)
    }

    @Test
    fun `controller pairs and sends keys over real TCP`() = io {
        server.responder = { if (it.startsWith("dumpsys power")) "  mWakefulness=Awake\n" else "" }
        val credentials = InMemoryCredentialStore()
        val factory = FireTvControllerFactory(
            credentials,
            connector,
            Dispatchers.IO,
            FireTvConfig(pairingTimeout = 5.seconds),
        )
        val device = TvDevice("fire", "Fire TV", "127.0.0.1", TvProtocol.FIRE_TV, port = server.port)
        val controller = factory.create(device)
        try {
            assertThat(expectTvError { controller.connect() }).isEqualTo(TvError.PairingRequired)
            // The fake TV accepts instantly, so the prompt may already be answered when startPairing returns.
            assertThat(controller.startPairing()).isAnyOf(PairingMethod.ACCEPT_ON_TV, PairingMethod.NONE)
            controller.finishPairing("")
            assertThat(controller.connectionState.value).isEqualTo(ConnectionState.Connected)

            controller.sendKey(RemoteKey.HOME)
            controller.sendText("a b")
            server.responder = { if (it.startsWith("for p in")) ShellCommands.LAUNCHED_MARKER else "" }
            controller.launchApp(KnownApp.NETFLIX)
            while (controller.powerState.value == PowerState.UNKNOWN) delay(10)

            val sent = server.commands.toList().filterNot { it.startsWith("dumpsys") }
            assertThat(sent).containsExactly(
                "input keyevent 3",
                "input text 'a%sb'",
                ShellCommands.launchApp(KnownApp.NETFLIX.fireTvPackages),
            ).inOrder()
            assertThat(controller.powerState.value).isEqualTo(PowerState.ON)
            // The key persisted by the controller is the one the TV now trusts.
            val stored = credentials.get(AdbKeyStore.SCOPE, AdbKeyStore.KEY_PUBLIC)!!.decodeToString()
            assertThat(server.trustedKeys).containsExactly(stored)
        } finally {
            controller.disconnect()
        }
    }

    private suspend fun connect(promptTimeout: Duration?, onPrompt: () -> Unit = {}): AdbSession =
        connector.connect("127.0.0.1", server.port, KEY, promptTimeout, onPrompt).also { sessions += it }

    private fun io(block: suspend CoroutineScope.() -> Unit) = runBlocking { withTimeout(20.seconds) { block() } }

    private suspend fun expectTvError(block: suspend () -> Unit): TvError {
        try {
            block()
        } catch (e: TvException) {
            return e.error
        }
        throw AssertionError("Expected a TvException")
    }

    private companion object {
        val KEY = AdbKey.generate()
    }
}
