package app.remoto.protocol.firetv

import app.remoto.core.model.TvError
import app.remoto.core.model.TvException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.time.Duration

/** In-memory adbd: decides authorization like a Fire TV and records every shell command. */
internal class FakeAdbConnector : AdbConnector {
    /** Whether the TV has "always allowed" the app's key. */
    @Volatile var authorized = false

    /** When set, connecting fails with this error (e.g. port closed). */
    @Volatile var connectError: TvError? = null

    @Volatile var promptsShown = 0
    @Volatile var lastAddress: Pair<String, Int>? = null
    val sessions = CopyOnWriteArrayList<FakeAdbSession>()
    val lastSession: FakeAdbSession get() = sessions.last()

    /** Output for each command; by default the TV is awake and every other command prints nothing. */
    @Volatile var responder: (String) -> String = { command ->
        if (command.startsWith("dumpsys power")) "  mWakefulness=Awake\n" else ""
    }

    private val decisions = Channel<Boolean>(Channel.UNLIMITED)

    /** The user's answer to the "Allow USB debugging?" prompt. */
    fun answerPrompt(accept: Boolean) {
        decisions.trySend(accept)
    }

    override suspend fun connect(
        host: String,
        port: Int,
        key: AdbKey,
        promptTimeout: Duration?,
        onPrompt: () -> Unit,
    ): AdbSession {
        lastAddress = host to port
        connectError?.let { throw TvException(it) }
        if (!authorized) {
            if (promptTimeout == null) throw TvException(TvError.PairingRequired)
            promptsShown++
            onPrompt()
            val accepted = withTimeoutOrNull(promptTimeout) { decisions.receive() }
                ?: throw TvException(TvError.PairingRejected, "timeout")
            if (!accepted) throw TvException(TvError.PairingRejected, "denied")
            authorized = true
        }
        return FakeAdbSession { responder(it) }.also { sessions += it }
    }
}

internal class FakeAdbSession(private val responder: (String) -> String) : AdbSession {
    val commands = CopyOnWriteArrayList<String>()

    /** Commands other than the power poll. */
    val userCommands: List<String> get() = commands.filterNot { it.startsWith("dumpsys power") }

    @Volatile var closed = false

    /** While set, the next command blocks until it completes (to observe queuing). */
    @Volatile var gate: CompletableDeferred<Unit>? = null

    /** Simulates the TV vanishing: every later command fails like a broken socket. */
    fun drop() {
        closed = true
    }

    override suspend fun shell(command: String): String {
        if (closed) throw TvException(TvError.Unreachable, "connection lost")
        commands += command
        gate?.let {
            gate = null
            it.await()
        }
        if (closed) throw TvException(TvError.Unreachable, "connection lost")
        return responder(command)
    }

    override fun close() {
        closed = true
    }
}
