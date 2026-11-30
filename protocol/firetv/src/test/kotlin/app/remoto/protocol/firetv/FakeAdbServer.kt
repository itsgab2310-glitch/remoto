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
 * (signatures verified with [AdbTestKeys], independently of the client code) and the `shell:` service.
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

    val commands = LinkedBlockingQueue<String>()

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

    /** Drops every open connection (like the TV losing Wi-Fi). */
    fun dropConnections() = sockets.forEach { it.close() }

    override fun close() {
        server.close()
        dropConnections()
    }

    private fun serve(socket: Socket) = try {
        socket.use { handle(AdbWire(it)) }
    } catch (e: IOException) {
        // Client went away.
    }

    private fun handle(wire: AdbWire) {
        val connect = wire.read()
        check(connect.command == AdbMessage.CNXN) { "Expected CNXN" }
        if (requireTls) {
            wire.write(AdbMessage.STLS, 0x01000000, 0)
            return
        }
        if (!authenticate(wire)) return
        wire.write(AdbMessage.CNXN, 0x01000001, 4096, BANNER)
        var remoteId = 100
        while (true) {
            val open = wire.read()
            if (open.command != AdbMessage.OPEN) continue
            val localId = open.arg0
            val destination = open.payload.decodeToString().trimEnd('\u0000')
            val streamId = remoteId++
            if (!destination.startsWith("shell:")) {
                wire.write(AdbMessage.CLSE, 0, localId)
                continue
            }
            val command = destination.removePrefix("shell:")
            commands += command
            wire.write(AdbMessage.OKAY, streamId, localId)
            val output = responder(command) ?: return
            // Split into small WRTEs, each acknowledged, like adbd does with large output.
            output.encodeToByteArray().asList().chunked(MAX_WRITE).forEach { chunk ->
                wire.write(AdbMessage.WRTE, streamId, localId, chunk.toByteArray())
                val ack = wire.read()
                check(ack.command == AdbMessage.OKAY && ack.arg0 == localId && ack.arg1 == streamId) { "Expected OKAY" }
            }
            wire.write(AdbMessage.CLSE, streamId, localId)
            val close = wire.read()
            check(close.command == AdbMessage.CLSE && close.arg0 == localId) { "Expected CLSE" }
        }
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
        val BANNER = "device::ro.product.name=mantis;ro.product.model=AFTMM;features=shell_v2,cmd".encodeToByteArray()
    }
}
