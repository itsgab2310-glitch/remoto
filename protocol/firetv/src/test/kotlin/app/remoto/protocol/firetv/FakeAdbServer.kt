package app.remoto.protocol.firetv

import java.io.Closeable
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.Collections
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.LinkedBlockingQueue
import kotlin.concurrent.thread
import kotlin.random.Random

/**
 * A minimal adbd on localhost speaking the real wire protocol: token/signature/public-key authentication
 * (signatures verified with [AdbTestKeys], independently of the client code) and the `shell:` service — both
 * one-shot commands (`shell:<command>`) and the long-lived shell reading lines from the stream (`shell:sh`), several
 * streams multiplexed on one connection, with adbd's flow control (one unacknowledged `WRTE` per stream).
 */
internal class FakeAdbServer : Closeable {
    enum class PromptAnswer { ACCEPT, DENY, IGNORE }

    private val server = ServerSocket(0, 10, InetAddress.getLoopbackAddress())
    private val sockets = CopyOnWriteArrayList<Socket>()

    val port: Int get() = server.localPort

    /** Public keys (ADB text form) adbd accepts signatures from: the "Always allow" list. */
    val trustedKeys: MutableSet<String> = Collections.synchronizedSet(mutableSetOf())

    /** Public keys received in `AUTH(RSAPUBLICKEY)`, i.e. prompts shown on the TV. */
    val prompts = LinkedBlockingQueue<String>()

    @Volatile var promptAnswer = PromptAnswer.ACCEPT
    @Volatile var requireTls = false

    /** Output of each shell command; `null` drops the connection instead (TV unplugged mid-command). */
    @Volatile var responder: (String) -> String? = { "" }

    /** Output of each line written to a persistent shell; `echo X` prints X by default. */
    @Volatile var shellResponder: (String) -> String? = { line ->
        if (line.startsWith("echo ")) line.removePrefix("echo ") + "\n" else ""
    }

    /** One-shot commands and persistent-shell lines, in the order received. */
    val commands = LinkedBlockingQueue<String>()

    /** Lines received on persistent shells only. */
    val shellLines = LinkedBlockingQueue<String>()

    /** Number of persistent shells opened. */
    @Volatile var shellsOpened = 0

    /** When true, the TV refuses persistent shells (like a service that cannot start). */
    @Volatile var refuseShells = false

    private val connections = CopyOnWriteArrayList<Connection>()

    init {
        thread(isDaemon = true, name = "fake-adbd") {
            while (!server.isClosed) {
                val socket = try {
                    server.accept()
                } catch (e: IOException) {
                    break
                }
                sockets += socket
                thread(isDaemon = true, name = "fake-adbd-conn") { serve(socket) }
            }
        }
    }

    /** Ends every persistent shell (the remote `sh` exits) while keeping the connections. */
    fun killShells() = connections.forEach { it.killShells() }

    /** Drops every open connection (like the TV losing Wi-Fi). */
    fun dropConnections() = sockets.forEach { it.close() }

    override fun close() {
        server.close()
        dropConnections()
    }

    /** Protocol violations detected by the fake adbd (tests assert there are none). */
    val errors = CopyOnWriteArrayList<Throwable>()

    private fun serve(socket: Socket) = try {
        socket.use { handle(AdbWire(it)) }
    } catch (e: IOException) {
        // Client went away.
    } catch (e: IllegalStateException) {
        errors += e
    }

    private fun handle(wire: AdbWire) {
        val connect = wire.read()
        check(connect.command == AdbMessage.CNXN) { "Expected CNXN" }
        if (requireTls) {
            wire.write(AdbMessage.STLS, 0x01000000, 0)
            return
        }
        if (!authenticate(wire)) return
        wire.write(AdbMessage.CNXN, 0x01000001, MAX_PAYLOAD, BANNER)
        val connection = Connection(wire)
        connections += connection
        try {
            connection.serve()
        } finally {
            connections -= connection
        }
    }

    /** One authenticated connection: a single reader loop; writes are synchronized (killShells comes from outside). */
    private inner class Connection(private val wire: AdbWire) {
        private inner class Stream(val localId: Int, val streamId: Int, val interactive: Boolean) {
            val pending = ArrayDeque<ByteArray>()
            var awaitingAck = false
            var closeWhenDrained = !interactive
            var closing = false
            val line = StringBuilder()
        }

        private val streams = mutableMapOf<Int, Stream>() // by our stream id
        private var nextId = 100

        fun serve() {
            while (true) {
                val message = wire.read()
                synchronized(this) { if (!handle(message)) return }
            }
        }

        fun killShells() = synchronized(this) {
            streams.values.filter { it.interactive && !it.closing }.forEach { close(it) }
        }

        /** Returns false to drop the connection. */
        private fun handle(message: AdbMessage): Boolean {
            when (message.command) {
                AdbMessage.OPEN -> {
                    val destination = message.payload.decodeToString().trimEnd('\u0000')
                    val localId = message.arg0
                    if (!destination.startsWith("shell:")) {
                        write(AdbMessage.CLSE, 0, localId)
                        return true
                    }
                    val command = destination.removePrefix("shell:")
                    val interactive = command == "sh" || command.isEmpty()
                    if (interactive && refuseShells) {
                        write(AdbMessage.CLSE, 0, localId)
                        return true
                    }
                    val stream = Stream(localId, nextId++, interactive)
                    streams[stream.streamId] = stream
                    write(AdbMessage.OKAY, stream.streamId, localId)
                    if (interactive) {
                        shellsOpened++
                    } else {
                        commands += command
                        val output = responder(command) ?: return false
                        enqueue(stream, output)
                    }
                }
                AdbMessage.WRTE -> {
                    val stream = streams[message.arg1] ?: return true
                    check(stream.interactive) { "WRTE to a one-shot shell" }
                    check(message.arg0 == stream.localId)
                    check(message.payload.size <= MAX_PAYLOAD) { "WRTE larger than the negotiated payload" }
                    write(AdbMessage.OKAY, stream.streamId, stream.localId)
                    for (byte in message.payload) {
                        val char = (byte.toInt() and 0xFF).toChar()
                        if (char != '\n') {
                            stream.line.append(char)
                            continue
                        }
                        val line = String(stream.line.toString().toByteArray(Charsets.ISO_8859_1), Charsets.UTF_8)
                        stream.line.clear()
                        commands += line
                        shellLines += line
                        val output = shellResponder(line) ?: return false
                        enqueue(stream, output)
                    }
                }
                AdbMessage.OKAY -> {
                    val stream = streams[message.arg1] ?: return true
                    check(message.arg0 == stream.localId)
                    check(stream.awaitingAck) { "Unexpected OKAY" }
                    stream.awaitingAck = false
                    pump(stream)
                }
                AdbMessage.CLSE -> {
                    val stream = streams.remove(message.arg1) ?: return true
                    // Host-initiated close: answer it. Our own close is already done.
                    if (!stream.closing) write(AdbMessage.CLSE, stream.streamId, stream.localId)
                }
            }
            return true
        }

        private fun enqueue(stream: Stream, output: String) {
            // Split into small WRTEs, each acknowledged, like adbd does with large output.
            output.encodeToByteArray().asList().chunked(MAX_WRITE).forEach { stream.pending += it.toByteArray() }
            pump(stream)
        }

        private fun pump(stream: Stream) {
            if (stream.awaitingAck || stream.closing) return
            val next = stream.pending.removeFirstOrNull()
            if (next != null) {
                write(AdbMessage.WRTE, stream.streamId, stream.localId, next)
                stream.awaitingAck = true
            } else if (stream.closeWhenDrained) {
                close(stream)
            }
        }

        private fun close(stream: Stream) {
            stream.closing = true
            write(AdbMessage.CLSE, stream.streamId, stream.localId)
        }

        private fun write(command: Int, arg0: Int, arg1: Int, payload: ByteArray = ByteArray(0)) =
            wire.write(command, arg0, arg1, payload)
    }

    /** Returns true once the client is authorized; false when the connection should just end. */
    private fun authenticate(wire: AdbWire): Boolean {
        val token = Random.nextBytes(20)
        wire.write(AdbMessage.AUTH, AdbMessage.AUTH_TOKEN, 0, token)
        val signature = wire.read()
        check(signature.command == AdbMessage.AUTH && signature.arg0 == AdbMessage.AUTH_SIGNATURE) { "Expected signature" }
        val trusted = synchronized(trustedKeys) { trustedKeys.toList() }
        if (trusted.any { AdbTestKeys.verify(it, token, signature.payload) }) return true
        // Unknown key: like adbd, send a fresh token; the client either gives up or sends its public key.
        wire.write(AdbMessage.AUTH, AdbMessage.AUTH_TOKEN, 0, Random.nextBytes(20))
        val publicKey = wire.read()
        check(publicKey.command == AdbMessage.AUTH && publicKey.arg0 == AdbMessage.AUTH_RSA_PUBLIC) { "Expected key" }
        return prompt(wire, publicKey.payload)
    }

    private fun prompt(wire: AdbWire, payload: ByteArray): Boolean {
        check(payload.last() == 0.toByte()) { "Public key must be NUL-terminated" }
        val key = payload.copyOf(payload.size - 1).decodeToString()
        prompts += key
        return when (promptAnswer) {
            PromptAnswer.ACCEPT -> {
                trustedKeys += key
                true
            }
            PromptAnswer.DENY -> false
            PromptAnswer.IGNORE -> {
                wire.read() // blocks until the client gives up and closes
                false
            }
        }
    }

    private companion object {
        const val MAX_WRITE = 1000
        const val MAX_PAYLOAD = 4096
        val BANNER = "device::ro.product.name=mantis;ro.product.model=AFTMM;features=shell_v2,cmd".encodeToByteArray()
    }
}
