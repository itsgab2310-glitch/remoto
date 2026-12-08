package app.remoto.protocol.skyq

import app.remoto.core.model.TvError
import app.remoto.core.model.TvException
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException

/**
 * Blocking transport for Sky Q remote commands on TCP 49160. One connection per key (that is how the box works).
 *
 * The box speaks a cut-down RFB (VNC) handshake. Like the reference clients (`sky-remote` `sendCommand`,
 * pyskyqremote `send_command`) we react to each chunk the box sends:
 * - a chunk shorter than 24 bytes is a handshake step: echo back its first `n` bytes, `n` = 12 for the first chunk
 *   (the `SKY 000.001\n` version string) and 1 afterwards (pick security type, then ClientInit);
 * - the first chunk of 24 bytes or more is the ServerInit: send the press packet, then the release packet, and close.
 *
 * [connectTimeoutMs] bounds the TCP connect; [totalTimeoutMs] bounds the whole exchange.
 */
internal class SkyQRemoteSocket(
    private val host: String,
    private val port: Int,
    private val connectTimeoutMs: Int,
    private val totalTimeoutMs: Int,
) {
    /** Sends [code] (press + release). Throws [TvException]: Unreachable, Timeout or Protocol. */
    fun send(code: Int) {
        val press = SkyQKeys.packet(code, pressed = true)
        val release = SkyQKeys.packet(code, pressed = false)
        val deadline = System.nanoTime() + totalTimeoutMs * 1_000_000L
        open().use { socket ->
            try {
                val input = socket.getInputStream()
                val output = socket.getOutputStream()
                val buffer = ByteArray(READ_BUFFER)
                var echoLength = FIRST_ECHO_LENGTH
                repeat(MAX_HANDSHAKE_STEPS) {
                    socket.soTimeout = remainingMs(deadline)
                    val n = input.read(buffer)
                    if (n < 0) throw TvException(TvError.Protocol("Sky Q closed the connection during the handshake"))
                    if (n < SERVER_INIT_MIN_LENGTH) {
                        output.write(buffer, 0, minOf(echoLength, n))
                        output.flush()
                        echoLength = 1
                    } else {
                        output.write(press)
                        output.write(release)
                        output.flush()
                        return
                    }
                }
                throw TvException(TvError.Protocol("Sky Q handshake did not finish"))
            } catch (e: SocketTimeoutException) {
                throw TvException(TvError.Timeout, "Sky Q did not answer in time", e)
            } catch (e: IOException) {
                throw TvException(TvError.Unreachable, e.message, e)
            }
        }
    }

    /** Opens and closes a TCP connection: proves the remote port is reachable. */
    fun probe() {
        open().close()
    }

    private fun open(): Socket {
        val socket = Socket()
        try {
            socket.tcpNoDelay = true
            socket.connect(InetSocketAddress(host, port), connectTimeoutMs)
            return socket
        } catch (e: SocketTimeoutException) {
            socket.close()
            throw TvException(TvError.Unreachable, "Sky Q did not accept the connection in time", e)
        } catch (e: IOException) {
            socket.close()
            throw TvException(TvError.Unreachable, e.message, e)
        } catch (e: IllegalArgumentException) {
            socket.close()
            throw TvException(TvError.Unreachable, "Invalid Sky Q address", e)
        } catch (e: SecurityException) {
            socket.close()
            throw TvException(TvError.Unreachable, e.message, e)
        }
    }

    private fun remainingMs(deadline: Long): Int {
        val left = (deadline - System.nanoTime()) / 1_000_000L
        if (left <= 0) throw TvException(TvError.Timeout, "Sky Q handshake took too long")
        return left.toInt()
    }

    companion object {
        internal const val FIRST_ECHO_LENGTH = 12
        internal const val SERVER_INIT_MIN_LENGTH = 24
        private const val READ_BUFFER = 1024
        /** Version, security, security result, ServerInit (+ slack): a box that keeps chatting is not a Sky Q. */
        private const val MAX_HANDSHAKE_STEPS = 8
    }
}
