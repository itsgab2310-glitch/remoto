package app.remoto.protocol.lg

import app.remoto.core.model.TvError
import app.remoto.core.model.TvException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.io.IOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.SSLException
import kotlin.time.Duration

/** The TLS certificate of the TV no longer matches the fingerprint pinned on first use. */
internal class CertificateChangedException(val fingerprint: String) :
    IOException("TV certificate changed (now $fingerprint)")

/**
 * A WebSocket opened with OkHttp, exposing open/close as coroutines. [onDropped] runs once when the socket
 * closes or fails after it was open (not after [close]).
 */
internal open class Socket(val url: String) : WebSocketListener() {
    private val opened = CompletableDeferred<Unit>()
    private val closed = CompletableDeferred<Unit>()
    @Volatile private var webSocket: WebSocket? = null
    @Volatile private var closedByUs = false
    @Volatile var onDropped: (() -> Unit)? = null

    val isClosed: Boolean get() = closed.isCompleted

    /** Opens the socket; throws [TvException] ([TvError.Unreachable]) or [CertificateChangedException]. */
    suspend fun open(client: OkHttpClient, timeout: Duration, pinCheck: PinningTrustManager? = null) {
        val ws = client.newWebSocket(Request.Builder().url(url).build(), this)
        webSocket = ws
        try {
            withTimeout(timeout) { opened.await() }
        } catch (e: TimeoutCancellationException) {
            ws.cancel()
            throw TvException(TvError.Unreachable, "No WebSocket answer from $url", e)
        } catch (e: Throwable) {
            ws.cancel()
            pinCheck?.mismatch?.let { throw CertificateChangedException(it) }
            generateSequence(e) { it.cause }.filterIsInstance<CertificateChangedException>().firstOrNull()?.let { throw it }
            if (e is TvException) throw e
            throw TvException(TvError.Unreachable, "Cannot open $url: ${e.describe()}", e)
        }
    }

    fun send(text: String): Boolean = webSocket?.takeIf { !isClosed }?.send(text) ?: false

    fun close() {
        closedByUs = true
        webSocket?.close(NORMAL_CLOSURE, null)
        webSocket?.cancel()
        markClosed()
    }

    protected open fun onSocketClosed() {}

    private fun markClosed() {
        if (closed.complete(Unit)) {
            onSocketClosed()
            if (!closedByUs && opened.isCompleted) onDropped?.invoke()
        }
    }

    override fun onOpen(webSocket: WebSocket, response: Response) {
        opened.complete(Unit)
    }

    override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
        webSocket.close(NORMAL_CLOSURE, null)
        markClosed()
    }

    override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
        markClosed()
    }

    override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
        opened.completeExceptionally(t)
        markClosed()
    }

    companion object {
        const val NORMAL_CLOSURE = 1000

        private fun Throwable.describe(): String = when (this) {
            is ConnectException -> "connection refused"
            is SocketTimeoutException -> "timeout"
            is UnknownHostException, is NoRouteToHostException -> "host not reachable"
            is SSLException -> "TLS handshake failed (${message})"
            else -> "${this::class.simpleName}: $message"
        }
    }
}

/**
 * The SSAP channel: JSON messages correlated by `id`. One-shot requests, subscriptions (several answers with
 * the same id) and the `register_0` handshake.
 */
internal class SsapSocket(url: String) : Socket(url) {
    private val ids = AtomicInteger()
    private val pending = ConcurrentHashMap<String, CompletableDeferred<JsonObject>>()
    private val subscriptions = ConcurrentHashMap<String, (JsonObject) -> Unit>()
    @Volatile private var registration: Channel<JsonObject>? = null

    /**
     * Sends `register` and waits for `registered`, returning the client key. When the TV answers with a
     * `PROMPT` response first, [onPrompt] runs and the wait continues for up to [pairingTimeout].
     *
     * Throws [TvError.PairingRejected] on an `error` answer, on timeout or on a closed socket once prompted;
     * [TvError.Timeout]/[TvError.Unreachable] when the TV does not react at all.
     */
    suspend fun register(
        payload: JsonObject,
        responseTimeout: Duration,
        pairingTimeout: Duration,
        onPrompt: () -> Unit,
    ): String {
        val answers = Channel<JsonObject>(Channel.UNLIMITED)
        registration = answers
        if (isClosed) answers.close()
        val message = buildJsonObject {
            put("type", "register")
            put("id", REGISTER_ID)
            put("payload", payload)
        }
        if (!send(message.toString())) throw closedError()

        // Phase 1: the TV either registers us right away (known client key) or says it shows a prompt.
        val first = try {
            withTimeout(responseTimeout) { answers.awaitKeyOrPrompt() }
        } catch (e: TimeoutCancellationException) {
            throw TvException(TvError.Timeout, "The TV did not answer the registration", e)
        }
        if (first != null) return first

        // Phase 2: the user accepts or denies on the TV.
        onPrompt()
        return try {
            withTimeout(pairingTimeout) { answers.awaitKey() }
        } catch (e: TimeoutCancellationException) {
            throw TvException(TvError.PairingRejected, "The prompt was not accepted in time", e)
        }
    }

    /** The client key, or `null` once the TV says it is showing the prompt. */
    private suspend fun Channel<JsonObject>.awaitKeyOrPrompt(): String? {
        while (true) {
            val answer = receiveCatching().getOrNull() ?: throw closedError()
            registrationResult(answer)?.let { return it }
            if (answer.isPrompt()) return null
        }
    }

    private suspend fun Channel<JsonObject>.awaitKey(): String {
        while (true) {
            val answer = receiveCatching().getOrNull()
                ?: throw TvException(TvError.PairingRejected, "The TV closed the connection during pairing")
            registrationResult(answer)?.let { return it }
        }
    }

    /** The client key when [answer] is `registered`; throws on `error`; `null` for anything else. */
    private fun registrationResult(answer: JsonObject): String? = when (answer.string("type")) {
        "registered" -> answer.obj("payload")?.string("client-key")
            ?: throw TvException(TvError.Protocol("registered without client-key"))
        "error" -> throw TvException(TvError.PairingRejected, "Registration refused: ${answer.string("error")}")
        else -> null
    }

    private fun JsonObject.isPrompt(): Boolean =
        string("type") == "response" && obj("payload")?.string("pairingType") == "PROMPT"

    /** Sends a `request` and returns the answer's payload; throws [TvError.Protocol] when the TV reports an error. */
    suspend fun request(uri: String, payload: JsonObject? = null, timeout: Duration): JsonObject {
        val id = ids.incrementAndGet().toString()
        val answer = CompletableDeferred<JsonObject>()
        pending[id] = answer
        try {
            if (isClosed || !send(message("request", id, uri, payload))) throw closedError()
            return checked(uri, withTimeout(timeout) { answer.await() })
        } catch (e: TimeoutCancellationException) {
            throw TvException(TvError.Timeout, "No answer to $uri", e)
        } finally {
            pending.remove(id)
        }
    }

    /**
     * Sends a `subscribe`: [onEvent] receives the first payload (also returned) and every later update.
     * Throws like [request] when the TV refuses the subscription.
     */
    suspend fun subscribe(uri: String, payload: JsonObject? = null, timeout: Duration, onEvent: (JsonObject) -> Unit): JsonObject {
        val id = ids.incrementAndGet().toString()
        val first = CompletableDeferred<JsonObject>()
        subscriptions[id] = { message ->
            if (!first.complete(message) && message.string("type") == "response") {
                message.obj("payload")?.takeIf { it.isSuccess() }?.let(onEvent)
            }
        }
        try {
            if (isClosed || !send(message("subscribe", id, uri, payload))) throw closedError()
            val result = checked(uri, withTimeout(timeout) { first.await() })
            onEvent(result)
            return result
        } catch (e: Throwable) {
            subscriptions.remove(id)
            if (e is TimeoutCancellationException) throw TvException(TvError.Timeout, "No answer to $uri", e)
            throw e
        }
    }

    override fun onMessage(webSocket: WebSocket, text: String) {
        // Real TV messages are a few KiB; refuse (and drop the connection on) anything absurd from a hostile device.
        if (text.length > MAX_INBOUND_MESSAGE_CHARS) {
            webSocket.close(1009, "message too big")
            return
        }
        val message = try {
            json.parseToJsonElement(text) as? JsonObject
        } catch (e: Exception) {
            null
        } ?: return
        val id = (message["id"] as? JsonPrimitive)?.content ?: return
        when {
            id == REGISTER_ID -> registration?.trySend(message)
            else -> pending.remove(id)?.complete(message) ?: subscriptions[id]?.invoke(message)
        }
    }

    override fun onSocketClosed() {
        registration?.close()
        val error = closedError()
        pending.values.forEach { it.completeExceptionally(error) }
        pending.clear()
        subscriptions.clear()
    }

    private fun closedError() = TvException(TvError.Unreachable, "Connection to the TV closed")

    private fun checked(uri: String, message: JsonObject): JsonObject {
        val payload = message.obj("payload") ?: JsonObject(emptyMap())
        if (message.string("type") == "error") {
            throw TvException(TvError.Protocol("$uri: ${message.string("error") ?: "error"}"))
        }
        if (!payload.isSuccess()) {
            val detail = payload.string("errorText") ?: payload.string("errorCode") ?: "returnValue false"
            throw TvException(TvError.Protocol("$uri: $detail"))
        }
        return payload
    }

    private fun JsonObject.isSuccess() = bool("returnValue") != false

    private fun message(type: String, id: String, uri: String, payload: JsonObject?): String = buildJsonObject {
        put("type", type)
        put("id", id)
        put("uri", uri)
        if (payload != null) put("payload", payload)
    }.toString()

    companion object {
        const val REGISTER_ID = "register_0"
        private val json = Json { ignoreUnknownKeys = true }
    }
}

/**
 * The "pointer input" socket: plain-text frames such as `type:button\nname:UP\n\n`. The same socket moves the
 * webOS "Magic Remote" cursor (`type:move`), clicks (`type:click`) and scrolls (`type:scroll`), as done by lgtv2 /
 * PyWebOSTV / aiowebostv.
 */
internal class PointerSocket(url: String) : Socket(url) {
    fun button(name: String): Boolean = send(buttonFrame(name))

    companion object {
        fun buttonFrame(name: String) = "type:button\nname:$name\n\n"

        /** Relative cursor move in TV pixels; `down:0` = no button held. */
        fun moveFrame(dx: Int, dy: Int) = "type:move\ndx:$dx\ndy:$dy\ndown:0\n\n"

        const val CLICK_FRAME = "type:click\n\n"

        /** Wheel scroll; positive `dy` scrolls the page down. */
        fun scrollFrame(dx: Int, dy: Int) = "type:scroll\ndx:$dx\ndy:$dy\n\n"
    }
}

/** Upper bound for one inbound WebSocket text message (1 Mi chars). */
internal const val MAX_INBOUND_MESSAGE_CHARS = 1 shl 20
