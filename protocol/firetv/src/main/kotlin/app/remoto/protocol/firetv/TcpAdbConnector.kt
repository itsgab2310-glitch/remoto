package app.remoto.protocol.firetv

import app.remoto.core.model.TvError
import app.remoto.core.model.TvException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.IOException
import java.net.ConnectException
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.time.Duration

/**
 * Minimal ADB host-side client over TCP — just the subset a remote needs: the `CNXN`/`AUTH` handshake (RSA
 * signature, then public-key prompt) and sequential `shell:` commands (`OPEN` → `WRTE`… → `CLSE`).
 * Follows AOSP `packages/modules/adb/protocol.txt`. No TLS (Android 11+ "Wireless debugging" pairing is a different,
 * TLS-only service on a random port: Fire TV's "ADB debugging" listens in clear text on 5555).
 *
 * Written in-house rather than through dadb because the controller needs to tell "key not authorized yet" apart
 * from "slow handshake" without popping a prompt, and to bound/cancel each phase separately; dadb hides both.
 */
internal class TcpAdbConnector(
    private val ioDispatcher: CoroutineDispatcher,
    private val connectTimeout: Duration,
    private val handshakeTimeout: Duration,
    private val commandTimeout: Duration,
) : AdbConnector {

    override suspend fun connect(
        host: String,
        port: Int,
        key: AdbKey,
        promptTimeout: Duration?,
        onPrompt: () -> Unit,
    ): AdbSession {
        val socket = Socket()
        try {
            return blockingCancellable(onCancel = socket::closeQuietly) {
                openSocket(socket, host, port)
                val wire = AdbWire(socket)
                val maxPayload = handshake(socket, wire, key, promptTimeout, onPrompt)
                socket.soTimeout = commandTimeout.millis()
                TcpAdbSession(socket, wire, maxPayload, ioDispatcher)
            }
        } catch (e: Throwable) {
            socket.closeQuietly()
            throw e
        }
    }

    /**
     * Runs blocking [block] on the IO dispatcher. Socket IO ignores thread interrupts, so cancellation of the caller
     * runs [onCancel] (closing the socket), which makes the blocked call fail and return.
     */
    private suspend fun <T> blockingCancellable(onCancel: () -> Unit, block: () -> T): T = coroutineScope {
        val work = async(ioDispatcher) { block() }
        try {
            work.await()
        } catch (e: CancellationException) {
            onCancel()
            throw e
        }
    }

    private fun openSocket(socket: Socket, host: String, port: Int) {
        try {
            socket.tcpNoDelay = true
            socket.connect(InetSocketAddress(host, port), connectTimeout.millis())
        } catch (e: ConnectException) {
            // RST from a host that is up: nothing listens on the ADB port (ADB debugging off, or not a Fire OS device).
            val refused = e.message?.contains("refused", ignoreCase = true) == true
            val error = if (refused) TvError.Protocol(FireTvController.ERROR_ADB_DISABLED) else TvError.Unreachable
            throw TvException(error, "Cannot connect to $host:$port", e)
        } catch (e: IOException) {
            throw TvException(TvError.Unreachable, "Cannot connect to $host:$port", e)
        }
    }

    /** Returns the maximum payload the device accepts. */
    private fun handshake(
        socket: Socket,
        wire: AdbWire,
        key: AdbKey,
        promptTimeout: Duration?,
        onPrompt: () -> Unit,
    ): Int {
        socket.soTimeout = handshakeTimeout.millis()
        var message = handshakeStep {
            wire.write(AdbMessage.CNXN, AdbMessage.VERSION, AdbMessage.HOST_MAX_PAYLOAD, AdbMessage.HOST_BANNER)
            wire.read()
        }
        if (message.command == AdbMessage.STLS) {
            throw TvException(TvError.Protocol(FireTvController.ERROR_ADB_TLS), "adbd requires TLS")
        }
        if (message.command == AdbMessage.AUTH && message.arg0 == AdbMessage.AUTH_TOKEN) {
            val token = message.payload
            message = handshakeStep {
                wire.write(AdbMessage.AUTH, AdbMessage.AUTH_SIGNATURE, 0, key.sign(token))
                wire.read()
            }
            if (message.command == AdbMessage.AUTH) {
                // Signature refused: the TV has never "always allowed" this key.
                if (promptTimeout == null) throw TvException(TvError.PairingRequired, "ADB key not authorized")
                message = awaitUserApproval(socket, wire, key, promptTimeout, onPrompt)
            }
        }
        if (message.command != AdbMessage.CNXN) {
            throw TvException(TvError.Protocol("Unexpected ADB handshake message ${message.name}"))
        }
        return message.arg1.coerceIn(AdbMessage.MIN_PAYLOAD, AdbMessage.HOST_MAX_PAYLOAD)
    }

    private fun awaitUserApproval(
        socket: Socket,
        wire: AdbWire,
        key: AdbKey,
        promptTimeout: Duration,
        onPrompt: () -> Unit,
    ): AdbMessage {
        handshakeStep { wire.write(AdbMessage.AUTH, AdbMessage.AUTH_RSA_PUBLIC, 0, key.publicKeyPayload) }
        onPrompt()
        socket.soTimeout = promptTimeout.millis()
        val reply = try {
            wire.read()
        } catch (e: SocketTimeoutException) {
            throw TvException(TvError.PairingRejected, "Not accepted on the TV within $promptTimeout", e)
        } catch (e: IOException) {
            throw TvException(TvError.PairingRejected, "The TV closed the connection (denied?)", e)
        }
        if (reply.command != AdbMessage.CNXN) throw TvException(TvError.PairingRejected, "Denied on the TV")
        return reply
    }

    private inline fun <T> handshakeStep(block: () -> T): T = try {
        block()
    } catch (e: SocketTimeoutException) {
        throw TvException(TvError.Timeout, "ADB handshake timed out", e)
    } catch (e: IOException) {
        throw TvException(TvError.Protocol("ADB handshake failed: ${e.message}"), cause = e)
    }
}

/** An authenticated connection; commands are serialized by [mutex]. */
private class TcpAdbSession(
    private val socket: Socket,
    private val wire: AdbWire,
    private val maxPayload: Int,
    private val ioDispatcher: CoroutineDispatcher,
) : AdbSession {
    private val mutex = Mutex()
    private var nextLocalId = 1

    override suspend fun shell(command: String): String = mutex.withLock {
        withContext(ioDispatcher) {
            try {
                exec(command)
            } catch (e: IOException) {
                close()
                throw TvException(TvError.Unreachable, "ADB connection lost", e)
            }
        }
    }

    private fun exec(command: String): String {
        val destination = "shell:$command".encodeToByteArray() + 0
        require(destination.size <= maxPayload) { "Command too long (${destination.size} > $maxPayload bytes)" }
        val localId = nextLocalId++
        wire.write(AdbMessage.OPEN, localId, 0, destination)
        val output = ByteArrayOutputStream()
        var remoteId = 0
        while (true) {
            val message = wire.read()
            if (message.arg1 != localId) continue // late message for an earlier stream
            when (message.command) {
                AdbMessage.OKAY -> remoteId = message.arg0
                AdbMessage.WRTE -> {
                    remoteId = message.arg0
                    if (output.size() < MAX_OUTPUT) output.write(message.payload)
                    wire.write(AdbMessage.OKAY, localId, remoteId)
                }
                AdbMessage.CLSE -> {
                    if (remoteId == 0) throw TvException(TvError.Protocol("The TV refused the shell service"))
                    wire.write(AdbMessage.CLSE, localId, remoteId)
                    return output.toString(Charsets.UTF_8.name())
                }
            }
        }
    }

    override fun close() = socket.closeQuietly()

    private companion object {
        const val MAX_OUTPUT = 1 shl 20
    }
}

/** One ADB packet: 24-byte little-endian header (command, arg0, arg1, length, checksum, magic) + payload. */
internal class AdbMessage(val command: Int, val arg0: Int, val arg1: Int, val payload: ByteArray) {
    val name: String
        get() = String(ByteArray(4) { (command shr (8 * it)).toByte() }, Charsets.US_ASCII)

    companion object {
        const val CNXN = 0x4e584e43
        const val AUTH = 0x48545541
        const val OPEN = 0x4e45504f
        const val OKAY = 0x59414b4f
        const val CLSE = 0x45534c43
        const val WRTE = 0x45545257
        const val STLS = 0x534c5453

        const val AUTH_TOKEN = 1
        const val AUTH_SIGNATURE = 2
        const val AUTH_RSA_PUBLIC = 3

        /** A_VERSION_MIN: adbd verifies payload checksums, which [AdbWire] always sends. */
        const val VERSION = 0x01000000
        const val MIN_PAYLOAD = 4096
        const val HOST_MAX_PAYLOAD = 256 * 1024
        const val HEADER_SIZE = 24
        val HOST_BANNER = "host::\u0000".encodeToByteArray()
    }
}

/** Reads and writes [AdbMessage]s on a socket. Not thread-safe: callers serialize access. */
internal class AdbWire(socket: Socket) {
    private val input = DataInputStream(BufferedInputStream(socket.getInputStream()))
    private val output = BufferedOutputStream(socket.getOutputStream())

    fun write(command: Int, arg0: Int, arg1: Int, payload: ByteArray = EMPTY) {
        val header = ByteBuffer.allocate(AdbMessage.HEADER_SIZE).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(command)
            .putInt(arg0)
            .putInt(arg1)
            .putInt(payload.size)
            .putInt(payload.sumOf { it.toInt() and 0xFF })
            .putInt(command.inv())
        output.write(header.array())
        output.write(payload)
        output.flush()
    }

    fun read(): AdbMessage {
        val headerBytes = ByteArray(AdbMessage.HEADER_SIZE)
        input.readFully(headerBytes)
        val header = ByteBuffer.wrap(headerBytes).order(ByteOrder.LITTLE_ENDIAN)
        val command = header.int
        val arg0 = header.int
        val arg1 = header.int
        val length = header.int
        header.int // checksum: TCP already guarantees integrity, and adbd ≥ 1.0.0.1 sends 0.
        val magic = header.int
        if (magic != command.inv() || length !in 0..MAX_INCOMING_PAYLOAD) {
            throw IOException("Corrupt ADB packet header")
        }
        val payload = ByteArray(length)
        input.readFully(payload)
        return AdbMessage(command, arg0, arg1, payload)
    }

    private companion object {
        val EMPTY = ByteArray(0)
        const val MAX_INCOMING_PAYLOAD = 1 shl 20
    }
}

private fun Duration.millis(): Int = inWholeMilliseconds.coerceIn(1, Int.MAX_VALUE.toLong()).toInt()

private fun Socket.closeQuietly() {
    try {
        close()
    } catch (ignored: IOException) {
        // Closing is best effort.
    }
}
