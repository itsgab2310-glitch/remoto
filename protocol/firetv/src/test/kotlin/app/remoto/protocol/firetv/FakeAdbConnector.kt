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

    /**
     * Output of each line written to the persistent shell; by default `echo X` prints X (so sync markers come back)
     * and anything else prints nothing.
     */
    @Volatile var shellResponder: (String) -> String = { line ->
        if (line.startsWith("echo ")) line.removePrefix("echo ") + "\n" else ""
    }

    /** When true, the TV refuses long-lived shell streams. */
    @Volatile var refuseStreams = false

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
        return FakeAdbSession(
            responder = { responder(it) },
            shellResponder = { shellResponder(it) },
            refuseStreams = { refuseStreams },
        ).also { sessions += it }
    }
}

/**
 * A fake ADB connection. [commands] records, in order, both one-shot shell commands and each line written to a
 * persistent shell stream.
 */
internal class FakeAdbSession(
    private val responder: (String) -> String,
    private val shellResponder: (String) -> String = { "" },
    private val refuseStreams: () -> Boolean = { false },
) : AdbSession {
    val commands = CopyOnWriteArrayList<String>()

    /** One-shot shell commands only. */
    val shellCommands = CopyOnWriteArrayList<String>()

    /** Lines written to persistent shell streams only. */
    val streamLines = CopyOnWriteArrayList<String>()

    /** Persistent shell streams opened, in order. */
    val streams = CopyOnWriteArrayList<FakeAdbStream>()

    /** Commands other than the power poll, the input probe and sync markers. */
    val userCommands: List<String> get() = commands.filterNot { isInternal(it) }

    @Volatile var closed = false

    /** While set, the next command or stream write blocks until it completes (to observe queuing). */
    @Volatile var gate: CompletableDeferred<Unit>? = null

    /** Simulates the TV vanishing: every later command fails like a broken socket. */
    fun drop() {
        closed = true
    }

    override suspend fun shell(command: String): String {
        if (closed) throw TvException(TvError.Unreachable, "connection lost")
        commands += command
        shellCommands += command
        awaitGate()
        if (closed) throw TvException(TvError.Unreachable, "connection lost")
        return responder(command)
    }

    override suspend fun openStream(service: String, onOutput: (ByteArray) -> Unit): AdbStream {
        if (closed) throw TvException(TvError.Unreachable, "connection lost")
        if (refuseStreams()) throw TvException(TvError.Protocol("refused"))
        return FakeAdbStream(service, onOutput).also { streams += it }
    }

    private suspend fun awaitGate() {
        gate?.let {
            gate = null
            it.await()
        }
    }

    override fun close() {
        closed = true
    }

    inner class FakeAdbStream(val service: String, private val onOutput: (ByteArray) -> Unit) : AdbStream {
        @Volatile var killed = false
        @Volatile var closedByHost = false

        override val isOpen: Boolean get() = !killed && !closedByHost && !closed

        /** The shell on the TV exits: later writes fail with STREAM_CLOSED. */
        fun kill() {
            killed = true
        }

        override suspend fun write(data: ByteArray) {
            if (closed) throw TvException(TvError.Unreachable, "connection lost")
            if (!isOpen) throw TvException(TvError.Protocol(AdbStream.STREAM_CLOSED))
            val lines = data.decodeToString().split("\n")
            check(lines.last().isEmpty()) { "Every write must end with a line break" }
            for (line in lines.dropLast(1)) {
                commands += line
                streamLines += line
            }
            awaitGate()
            if (closed) throw TvException(TvError.Unreachable, "connection lost")
            for (line in lines.dropLast(1)) {
                val output = shellResponder(line)
                if (output.isNotEmpty()) onOutput(output.encodeToByteArray())
            }
        }

        override fun close() {
            closedByHost = true
        }
    }

    companion object {
        fun isInternal(command: String): Boolean =
            command.startsWith("dumpsys power") ||
                command.startsWith(Getevent.COMMAND) ||
                command.startsWith("echo ${InputProbe.DEVICE_MARKER}") ||
                command.startsWith("echo ${PersistentShell.SYNC_PREFIX}")
    }
}
