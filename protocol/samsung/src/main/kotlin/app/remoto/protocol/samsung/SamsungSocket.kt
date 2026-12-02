package app.remoto.protocol.samsung

import app.remoto.core.model.TvError
import app.remoto.core.model.TvException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.serialization.json.JsonElement
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener

/** Which WebSocket endpoint a TV is paired on, persisted as [stored]. */
internal enum class Transport(val stored: String) {
    /** `wss://<host>:8002/…` with a token (Tizen 2018+, many 2017 models). */
    SECURE("wss"),

    /** `ws://<host>:8001/…`, no token (2016–2017 models). */
    LEGACY("ws"),
    ;

    companion object {
        fun fromStored(value: String?): Transport? = entries.firstOrNull { it.stored == value }
    }
}

/**
 * One `samsung.remote.control` WebSocket. [connected] completes with the `data` of `ms.channel.connect` (the TV
 * accepted us), or exceptionally with [TvError.PairingRejected] (`ms.channel.unauthorized`, `ms.channel.timeOut`,
 * channel closed before being accepted) or the network/TLS error. Once connected, other events go to [onEvent] and
 * an end not caused by [close] to the lost callback (see [setOnLost]).
 */
internal class SamsungSocket(
    val transport: Transport,
    private val trustManager: PinningTrustManager?,
    private val onOpened: (() -> Unit)?,
) : WebSocketListener() {

    val opened = CompletableDeferred<Unit>()
    val connected = CompletableDeferred<JsonElement?>()

    /** True once the WebSocket upgrade succeeded (the TV is now deciding whether to accept us). */
    @Volatile var wasOpened = false
        private set

    @Volatile var onEvent: ((String, JsonElement?) -> Unit)? = null

    @Volatile lateinit var webSocket: WebSocket

    private var onLost: (() -> Unit)? = null
    private var ended = false
    private var closedByUs = false

    /** SHA-256 of the certificate presented on a [Transport.SECURE] connection. */
    val fingerprint: String? get() = trustManager?.observed

    /** Registers the callback for an unexpected end; runs it right away if the socket already ended. */
    fun setOnLost(callback: () -> Unit) {
        val runNow = synchronized(this) {
            onLost = callback
            ended && !closedByUs
        }
        if (runNow) callback()
    }

    fun send(text: String): Boolean = webSocket.send(text)

    fun close() {
        synchronized(this) { closedByUs = true }
        if (this::webSocket.isInitialized && !webSocket.close(NORMAL_CLOSURE, null)) webSocket.cancel()
    }

    fun cancel() {
        synchronized(this) { closedByUs = true }
        if (this::webSocket.isInitialized) webSocket.cancel()
    }

    override fun onOpen(webSocket: WebSocket, response: Response) {
        wasOpened = true
        opened.complete(Unit)
        onOpened?.invoke()
    }

    override fun onMessage(webSocket: WebSocket, text: String) {
        // Real TV messages are a few KiB; refuse (and drop the connection on) anything absurd from a hostile device.
        if (text.length > MAX_INBOUND_MESSAGE_CHARS) {
            webSocket.close(1009, "message too big")
            return
        }
        val (event, data) = SamsungMessages.parseEvent(text) ?: return
        when (event) {
            SamsungMessages.EVENT_CONNECT -> connected.complete(data)
            SamsungMessages.EVENT_UNAUTHORIZED ->
                connected.completeExceptionally(TvException(TvError.PairingRejected, "Access denied on the TV"))
            SamsungMessages.EVENT_TIMEOUT ->
                connected.completeExceptionally(TvException(TvError.PairingRejected, "The TV prompt timed out"))
            else -> if (connected.isCompleted) onEvent?.invoke(event, data)
        }
    }

    override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
        webSocket.close(NORMAL_CLOSURE, null)
        ended(null, null, "closed by the TV ($code${if (reason.isNotEmpty()) " $reason" else ""})")
    }

    override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = ended(null, null, "closed ($code)")

    override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) =
        ended(t, response?.code, t.message ?: t::class.java.simpleName)

    private fun ended(cause: Throwable?, httpCode: Int?, detail: String) {
        val callback = synchronized(this) {
            if (ended) return
            ended = true
            onLost.takeUnless { closedByUs }
        }
        // Closed without an `ms.channel.*` answer: the TV refused us (older models just drop the channel on "Deny").
        val error = cause?.toTvError(httpCode) ?: TvError.PairingRejected
        val exception = TvException(error, "Samsung channel $detail", cause)
        opened.completeExceptionally(exception)
        if (!connected.completeExceptionally(exception)) callback?.invoke()
    }

    private companion object {
        const val NORMAL_CLOSURE = 1000
    }
}

/** Upper bound for one inbound WebSocket text message (1 Mi chars). */
internal const val MAX_INBOUND_MESSAGE_CHARS = 1 shl 20
