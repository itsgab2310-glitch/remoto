package app.remoto.protocol.samsung

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * MockWebServer dispatcher emulating a Samsung Tizen TV: REST `/api/v2/` (device info, app launch) and the
 * `samsung.remote.control` WebSocket channel with its "Allow / Deny" prompt.
 */
class FakeSamsungTv : Dispatcher() {
    enum class Prompt { ACCEPT_NOW, ACCEPT_LATER, DENY, TV_TIMEOUT, IGNORE }

    /** What happens when a client connects without a valid token. */
    @Volatile var prompt = Prompt.ACCEPT_NOW
    @Volatile var acceptDelayMs = 300L
    /** Token handed out on acceptance; `null` = legacy TV without tokens. */
    @Volatile var issueToken: String? = "tok-1"
    val validTokens: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    @Volatile var powerState: String? = "on"
    @Volatile var wifiMac: String? = "fc:f1:52:01:02:03"
    @Volatile var tokenAuthSupport: String? = "true"
    @Volatile var restAvailable = true
    /** Answer to `ed.installedApp.get`; `null` = never answers. */
    @Volatile var installedApps: String? = null
    /** App ids `POST /api/v2/applications/<id>` succeeds for. */
    val restApps: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    val channelRequests = CopyOnWriteArrayList<RecordedRequest>()
    val restRequests = CopyOnWriteArrayList<RecordedRequest>()
    val messages = CopyOnWriteArrayList<JsonObject>()
    private val sockets = CopyOnWriteArrayList<WebSocket>()
    private val timer = Executors.newSingleThreadScheduledExecutor()

    override fun shutdown() {
        timer.shutdownNow()
    }

    fun messagesWithMethod(method: String) = messages.filter { it["method"]?.jsonPrimitive?.content == method }

    fun keyMessages() = messagesWithMethod("ms.remote.control")
        .map { it["params"]!!.jsonObject }
        .filter { it["TypeOfRemote"]?.jsonPrimitive?.content == "SendRemoteKey" }

    /** Sends [text] to every connected client. */
    fun broadcast(text: String) = sockets.forEach { it.send(text) }

    /** Closes every channel from the TV side (e.g. the TV going to standby). Abrupt loss = shutting the server down. */
    fun dropAll() {
        sockets.forEach { it.close(1001, "going away") }
        sockets.clear()
    }

    override fun dispatch(request: RecordedRequest): MockResponse {
        val path = request.requestUrl?.encodedPath.orEmpty()
        if (path == "/api/v2/channels/samsung.remote.control") {
            channelRequests += request
            return MockResponse().withWebSocketUpgrade(Channel(request.requestUrl?.queryParameter("token")))
        }
        restRequests += request
        if (!restAvailable) return MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AT_START)
        if (path == "/api/v2/" && request.method == "GET") return MockResponse().setBody(deviceInfo())
        if (path.startsWith("/api/v2/applications/") && request.method == "POST") {
            val id = path.removePrefix("/api/v2/applications/")
            return if (id in restApps) MockResponse().setBody("true") else MockResponse().setResponseCode(404)
        }
        return MockResponse().setResponseCode(404)
    }

    private fun deviceInfo(): String {
        val fields = listOfNotNull(
            powerState?.let { "\"PowerState\":\"$it\"" },
            wifiMac?.let { "\"wifiMac\":\"$it\"" },
            tokenAuthSupport?.let { "\"TokenAuthSupport\":\"$it\"" },
            "\"modelName\":\"QE55Q80TATXZT\"",
            "\"name\":\"[TV] Samsung Q80 55\"",
            "\"networkType\":\"wireless\"",
        )
        return """{"device":{${fields.joinToString(",")}},"name":"[TV] Samsung Q80 55","type":"Samsung SmartTV","version":"2.0.25"}"""
    }

    private inner class Channel(private val token: String?) : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
            sockets += webSocket
            if (token != null && token in validTokens) return accept(webSocket, token)
            when (prompt) {
                Prompt.ACCEPT_NOW -> accept(webSocket, newToken())
                Prompt.ACCEPT_LATER -> timer.schedule({ accept(webSocket, newToken()) }, acceptDelayMs, TimeUnit.MILLISECONDS)
                Prompt.DENY -> timer.schedule({
                    webSocket.send("""{"event":"ms.channel.unauthorized"}""")
                    webSocket.close(1000, "unauthorized")
                }, 100, TimeUnit.MILLISECONDS)
                Prompt.TV_TIMEOUT -> timer.schedule({
                    webSocket.send("""{"event":"ms.channel.timeOut"}""")
                }, 500, TimeUnit.MILLISECONDS)
                Prompt.IGNORE -> Unit
            }
        }

        private fun newToken(): String? = issueToken?.also { validTokens += it }

        private fun accept(webSocket: WebSocket, token: String?) {
            val tokenField = token?.let { ""","token":"$it"""" }.orEmpty()
            webSocket.send(
                """{"data":{"clients":[{"attributes":{"name":"UmVtb3Rv"},"isHost":false}],"id":"abc"$tokenField},""" +
                    """"event":"ms.channel.connect"}""",
            )
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            val json = Json.parseToJsonElement(text).jsonObject
            messages += json
            val event = json["params"]?.jsonObject?.get("event")?.jsonPrimitive?.content
            if (event == "ed.installedApp.get") {
                installedApps?.let {
                    webSocket.send("""{"data":{"data":$it},"event":"ed.installedApp.get","from":"host"}""")
                }
            }
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            webSocket.close(1000, null)
            sockets -= webSocket
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            sockets -= webSocket
        }
    }
}
