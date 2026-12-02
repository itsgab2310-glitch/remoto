package app.remoto.protocol.lg

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.RecordedRequest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * A scripted LG webOS TV behind MockWebServer: the SSAP socket at `/` and the pointer-input socket at
 * `/resources/<token>/netinput.pointer.sock`.
 */
class FakeWebOsTv : Dispatcher() {

    enum class Prompt { ACCEPT, DENY, IGNORE }

    data class Received(val type: String, val id: String, val uri: String, val payload: JsonObject?)

    /** `ws://127.0.0.1:<port>` (or `wss://`): base of the socketPath handed out for the pointer socket. */
    @Volatile var pointerBase: String = ""

    @Volatile var prompt = Prompt.ACCEPT
    @Volatile var promptDelayMs = 150L
    @Volatile var issuedKey = "key-1"

    /** When true, a register with an unknown client key gets an `error` instead of a prompt. */
    @Volatile var rejectUnknownKeys = false
    val validKeys: MutableSet<String> = ConcurrentHashMap.newKeySet()

    @Volatile var volume = 12
    @Volatile var muted = false
    @Volatile var powerState: JsonObject = buildJsonObject { put("state", "Active") }
    val installedApps: MutableSet<String> = ConcurrentHashMap.newKeySet<String>().apply {
        addAll(listOf("netflix", "youtube.leanback.v4", "amazon", "com.disney.disneyplus-prod"))
    }
    @Volatile var launchPoints: List<Pair<String, String>> = listOf(
        "netflix" to "Netflix",
        "youtube.leanback.v4" to "YouTube",
        "amazon" to "Prime Video",
        "com.disney.disneyplus-prod" to "Disney+",
    )

    /** Per-URI payload overrides (the request payload in, the response payload out). */
    val handlers = ConcurrentHashMap<String, (JsonObject?) -> JsonObject>()

    /** URIs whose `subscribe` (only) is answered with an error. */
    val refusedSubscriptions: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /** URIs answered with `{"type":"error"}`. */
    val errors = ConcurrentHashMap<String, String>()

    val registrations = CopyOnWriteArrayList<JsonObject>()
    val received = CopyOnWriteArrayList<Received>()
    val pointerFrames = CopyOnWriteArrayList<String>()
    val mainSockets = CopyOnWriteArrayList<WebSocket>()
    val pointerSockets = CopyOnWriteArrayList<WebSocket>()
    private val subscriptions = ConcurrentHashMap<String, Pair<WebSocket, String>>()
    private val timer = Executors.newSingleThreadScheduledExecutor()

    fun requestsTo(uri: String): List<Received> = received.filter { it.uri == uri }
    fun uris(): List<String> = received.map { it.uri }

    override fun dispatch(request: RecordedRequest): MockResponse {
        val path = request.path.orEmpty()
        return when {
            path == "/" -> MockResponse().withWebSocketUpgrade(MainSocket())
            path.startsWith("/resources/") -> MockResponse().withWebSocketUpgrade(PointerListener())
            else -> MockResponse().setResponseCode(404)
        }
    }

    /** Sends an update to the subscriber of [uri]. */
    fun push(uri: String, payload: JsonObject) {
        val (socket, id) = subscriptions[uri] ?: error("No subscription to $uri")
        socket.send(response(id, payload))
    }

    fun hasSubscription(uri: String) = subscriptions.containsKey(uri)

    /** Closes the TV side of the SSAP socket(s) (as a TV going to standby does). */
    fun dropMain() = mainSockets.forEach { it.close(1001, "going away") }
    fun dropPointers() = pointerSockets.forEach { it.close(1001, "going away") }

    override fun shutdown() {
        timer.shutdownNow()
    }

    private inner class MainSocket : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
            mainSockets += webSocket
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            webSocket.close(1000, null)
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            val message = Json.parseToJsonElement(text) as JsonObject
            val type = message.str("type")
            val id = message.str("id")
            val payload = message["payload"] as? JsonObject
            when (type) {
                "register" -> register(webSocket, payload!!)
                "request", "subscribe" -> {
                    val uri = message.str("uri")
                    received += Received(type, id, uri, payload)
                    (errors[uri] ?: if (type == "subscribe" && uri in refusedSubscriptions) "500 cannot subscribe" else null)?.let {
                        webSocket.send(
                            buildJsonObject {
                                put("type", "error")
                                put("id", id)
                                put("error", it)
                                put("payload", JsonObject(emptyMap()))
                            }.toString(),
                        )
                        return
                    }
                    if (type == "subscribe") subscriptions[uri] = webSocket to id
                    webSocket.send(response(id, answer(uri, payload)))
                    afterRequest(uri)
                }
            }
        }
    }

    private inner class PointerListener : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
            pointerSockets += webSocket
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            webSocket.close(1000, null)
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            pointerFrames += text
        }
    }

    private fun register(socket: WebSocket, payload: JsonObject) {
        registrations += payload
        val key = (payload["client-key"] as? JsonPrimitive)?.content
        if (key != null && key in validKeys) {
            socket.send(registered(key))
            return
        }
        if (key != null && rejectUnknownKeys) {
            socket.send(registerError("401 invalid client-key"))
            return
        }
        socket.send(
            buildJsonObject {
                put("type", "response")
                put("id", SsapSocket.REGISTER_ID)
                putJsonObject("payload") { put("pairingType", "PROMPT") }
            }.toString(),
        )
        val outcome = prompt
        if (outcome == Prompt.IGNORE) return
        timer.schedule({
            if (outcome == Prompt.ACCEPT) {
                validKeys += issuedKey
                socket.send(registered(issuedKey))
            } else {
                socket.send(registerError("403 User denied access"))
            }
        }, promptDelayMs, TimeUnit.MILLISECONDS)
    }

    private fun registered(key: String) = buildJsonObject {
        put("type", "registered")
        put("id", SsapSocket.REGISTER_ID)
        putJsonObject("payload") { put("client-key", key) }
    }.toString()

    private fun registerError(error: String) = buildJsonObject {
        put("type", "error")
        put("id", SsapSocket.REGISTER_ID)
        put("error", error)
        put("payload", JsonObject(emptyMap()))
    }.toString()

    private fun answer(uri: String, payload: JsonObject?): JsonObject {
        handlers[uri]?.let { return it(payload) }
        return when (uri) {
            Ssap.GET_VOLUME -> volumePayload()
            Ssap.POWER_STATE -> powerState
            Ssap.POINTER_SOCKET -> buildJsonObject { put("socketPath", "$pointerBase/resources/0123abcd/netinput.pointer.sock") }
            Ssap.LAUNCH_POINTS -> buildJsonObject {
                put(
                    "launchPoints",
                    buildJsonArray {
                        launchPoints.forEach { (id, title) ->
                            add(buildJsonObject { put("id", id); put("title", title); put("launchPointId", "${id}_default") })
                        }
                    },
                )
            }
            Ssap.LAUNCH -> {
                val id = (payload?.get("id") as? JsonPrimitive)?.content
                if (id in installedApps) buildJsonObject { put("id", id) } else buildJsonObject {
                    put("returnValue", false)
                    put("errorCode", -101)
                    put("errorText", "app does not exist")
                }
            }
            Ssap.SET_VOLUME -> {
                volume = (payload!!["volume"] as JsonPrimitive).content.toInt()
                JsonObject(emptyMap())
            }
            Ssap.SET_MUTE -> {
                muted = (payload!!["mute"] as JsonPrimitive).content.toBoolean()
                JsonObject(emptyMap())
            }
            else -> JsonObject(emptyMap())
        }
    }

    /** Like a real TV, volume changes are pushed to the subscriber (webOS 4 shape: flat fields). */
    private fun afterRequest(uri: String) {
        if (uri in setOf(Ssap.SET_VOLUME, Ssap.SET_MUTE) && hasSubscription(Ssap.GET_VOLUME)) {
            push(Ssap.GET_VOLUME, buildJsonObject { put("volume", volume); put("muted", muted); put("changed", JsonArray(listOf(JsonPrimitive("volume")))) })
        }
    }

    /** webOS 5+ shape. */
    private fun volumePayload() = buildJsonObject {
        putJsonObject("volumeStatus") {
            put("volume", volume)
            put("muteStatus", muted)
            put("maxVolume", 100)
            put("soundOutput", "tv_speaker")
        }
        put("callerId", "secondscreen.client")
    }

    private fun response(id: String, payload: JsonObject) = buildJsonObject {
        put("type", "response")
        put("id", id)
        put("payload", JsonObject(payload + ("returnValue" to (payload["returnValue"] ?: JsonPrimitive(true)))))
    }.toString()

    private fun JsonObject.str(key: String): String = (this[key] as JsonPrimitive).content
}
