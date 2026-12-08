package app.remoto.protocol.skyq

import java.io.DataInputStream
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.Collections
import kotlin.concurrent.thread

/**
 * A fake Sky Q remote port (TCP 49160) reproducing the box's RFB-like handshake:
 * `SKY 000.001\n` (12 bytes) → expects the 12 bytes echoed; security types `[1, 1]` → expects 1 byte;
 * security result `[0, 0, 0, 0]` → expects 1 byte; ServerInit (≥ 24 bytes) → reads the two 8-byte packets.
 *
 * [mode] SILENT accepts and never speaks (handshake timeout); CLOSE closes right after accepting.
 */
class FakeSkyQ(private val mode: Mode = Mode.NORMAL) : AutoCloseable {
    enum class Mode { NORMAL, SILENT, CLOSE }

    /** One entry per completed key connection: the 16 bytes the client sent after ServerInit. */
    val commands: MutableList<ByteArray> = Collections.synchronizedList(mutableListOf())
    /** Handshake replies the client sent, per connection (12, 1, 1 bytes expected). */
    val handshakeReplies: MutableList<List<ByteArray>> = Collections.synchronizedList(mutableListOf())
    val errors: MutableList<Throwable> = Collections.synchronizedList(mutableListOf())
    @Volatile var connections = 0
        private set
    /** Connections closed by the client before echoing the version (connect() reachability probes). */
    @Volatile var probes = 0
        private set

    private val server = ServerSocket(0, 50, InetAddress.getLoopbackAddress())
    val port: Int get() = server.localPort
    private val open = Collections.synchronizedList(mutableListOf<Socket>())

    init {
        thread(isDaemon = true, name = "fake-skyq") {
            while (!server.isClosed) {
                val socket = try { server.accept() } catch (_: IOException) { break }
                connections++
                open += socket
                // Sequential on purpose: proves the client never overlaps key connections.
                try { serve(socket) } catch (e: Throwable) { errors += e } finally { if (mode != Mode.SILENT) socket.close() }
            }
        }
    }

    private fun serve(socket: Socket) {
        when (mode) {
            Mode.SILENT -> return
            Mode.CLOSE -> { socket.close(); return }
            Mode.NORMAL -> Unit
        }
        socket.soTimeout = 5_000
        val out = socket.getOutputStream()
        val input = DataInputStream(socket.getInputStream())
        val replies = mutableListOf<ByteArray>()
        fun step(send: ByteArray, expect: Int) {
            out.write(send); out.flush()
            replies += ByteArray(expect).also(input::readFully)
        }
        try {
            step(VERSION, 12)
        } catch (_: IOException) {
            probes++ // reachability probe: the client connected and closed without a handshake
            return
        }
        step(byteArrayOf(1, 1), 1)
        step(byteArrayOf(0, 0, 0, 0), 1)
        out.write(SERVER_INIT); out.flush()
        val command = ByteArray(16).also(input::readFully)
        // Client must close after the two packets.
        check(input.read() == -1) { "client sent more than two packets" }
        handshakeReplies += replies
        commands += command
    }

    /** Waits (real time) until [count] commands were received; returns them. */
    fun awaitCommands(count: Int, timeoutMs: Long = 10_000): List<ByteArray> {
        val end = System.currentTimeMillis() + timeoutMs
        while (commands.size < count && errors.isEmpty() && System.currentTimeMillis() < end) Thread.sleep(5)
        if (errors.isNotEmpty()) throw AssertionError("fake Sky Q failed", errors.first())
        return synchronized(commands) { commands.toList() }
    }

    override fun close() {
        server.close()
        open.forEach { runCatching { it.close() } }
    }

    companion object {
        val VERSION = "SKY 000.001\n".toByteArray(Charsets.US_ASCII)
        /** 24-byte header (framebuffer w/h, pixel format, name length) + name. */
        val SERVER_INIT = ByteArray(24).also { it[23] = 5 } + "SkyQ ".toByteArray(Charsets.US_ASCII)

        fun expected(code: Int): ByteArray = byteArrayOf(
            4, 1, 0, 0, 0, 0, (224 + (code shr 4)).toByte(), (code and 15).toByte(),
            4, 0, 0, 0, 0, 0, (224 + (code shr 4)).toByte(), (code and 15).toByte(),
        )
    }
}
