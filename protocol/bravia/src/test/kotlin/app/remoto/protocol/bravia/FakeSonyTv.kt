package app.remoto.protocol.bravia

import app.remoto.core.model.CredentialStore
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.RecordedRequest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

/** A recorded call to the fake TV. */
data class FakeCall(val path: String, val method: String?, val version: String?, val body: String, val request: RecordedRequest) {
    val json: JsonObject? get() = runCatching { Json.parseToJsonElement(body).jsonObject }.getOrNull()
}

/**
 * MockWebServer dispatcher emulating a Sony Bravia. Auth: accepts [psk] via X-Auth-PSK or the `auth` cookie
 * [cookie]; PIN registration answers 401 until called with Basic auth of [pin].
 */
class FakeSonyTv : Dispatcher() {
    var psk: String? = "0000"
    var pin: String = "1234"
    var cookie: String = "cookie-abc"
    var authRequired = true
    var power = "active"
    var volume = 20
    var maxVolume = 100
    var muted = false
    var remoteInfoAvailable = true
    var textFormV11Supported = true
    var setPowerSupported = true
    val calls = CopyOnWriteArrayList<FakeCall>()
    private val overrides = ConcurrentHashMap<String, () -> MockResponse>()

    /** Replaces the response for a JSON-RPC [method]. */
    fun override(method: String, response: () -> MockResponse) {
        overrides[method] = response
    }

    fun callsTo(method: String) = calls.filter { it.method == method }

    override fun dispatch(request: RecordedRequest): MockResponse {
        val body = request.body.readUtf8()
        val path = request.path.orEmpty()
        if (path == "/sony/ircc") {
            calls += FakeCall(path, null, null, body, request)
            return if (authorized(request)) MockResponse().setBody("<ok/>") else MockResponse().setResponseCode(403)
        }
        val json = Json.parseToJsonElement(body).jsonObject
        val method = json["method"]!!.jsonPrimitive.content
        val version = json["version"]!!.jsonPrimitive.content
        val id = json["id"]!!.jsonPrimitive.content
        calls += FakeCall(path, method, version, body, request)
        overrides[method]?.let { return it() }

        if (method == "actRegister") return register(request, id)
        if (method != "getPowerStatus" && method != "getRemoteControllerInfo" && !authorized(request)) {
            return MockResponse().setResponseCode(403).setBody("""{"error":[403,"Forbidden"],"id":$id}""")
        }
        val result = when (method) {
            "getPowerStatus" -> """[{"status":"$power"}]"""
            "setPowerStatus" -> if (setPowerSupported) {
                power = if (body.contains("\"status\":true")) "active" else "standby"
                "[]"
            } else return error(id, 12, "No Such Method")
            "getSystemInformation" ->
                """[{"product":"TV","model":"KD-55X75WL","name":"BRAVIA","macAddr":"fc-f1-52-aa-bb-cc"}]"""
            "getNetworkSettings" ->
                """[[{"netif":"wlan0","hwAddr":"11:22:33:44:55:66","ipAddrV4":"10.0.0.9"},""" +
                    """{"netif":"eth0","hwAddr":"aa:bb:cc:dd:ee:ff","ipAddrV4":"127.0.0.1"}]]"""
            "getRemoteControllerInfo" -> if (remoteInfoAvailable) {
                """[{"bundled":true,"type":"RM-J1100"},[{"name":"Confirm","value":"TV-CONFIRM"},""" +
                    """{"name":"Home","value":"TV-HOME"}]]"""
            } else return error(id, 12, "No Such Method")
            "getVolumeInformation" ->
                """[[{"target":"speaker","volume":$volume,"mute":$muted,"maxVolume":$maxVolume,"minVolume":0},""" +
                    """{"target":"headphone","volume":5,"mute":false,"maxVolume":100,"minVolume":0}]]"""
            "setAudioVolume" -> {
                volume = Regex("\"volume\":\"(\\d+)\"").find(body)!!.groupValues[1].toInt()
                "[]"
            }
            "getApplicationList" ->
                """[[{"title":"Netflix","uri":"com.sony.dtv.com.netflix.ninja.com.netflix.ninja.MainActivity"},""" +
                    """{"title":"YouTube","uri":"com.sony.dtv.com.google.android.youtube.tv.com.google.android.apps.youtube.tv.activity.ShellActivity"},""" +
                    """{"title":"Disney+","uri":"com.sony.dtv.disney.plus.Main"},""" +
                    """{"title":"Prime Video","uri":"com.sony.dtv.amazon.Main"}]]"""
            "setActiveApp" -> "[]"
            "setTextForm" -> if (version == "1.1" && !textFormV11Supported) {
                return error(id, 14, "Unsupported Version")
            } else "[]"
            else -> return error(id, 12, "No Such Method")
        }
        return MockResponse().setBody("""{"result":$result,"id":$id}""")
    }

    private fun authorized(request: RecordedRequest): Boolean {
        if (!authRequired) return true
        val headerPsk = request.getHeader("X-Auth-PSK")
        if (headerPsk != null && headerPsk == psk) return true
        return request.getHeader("Cookie")?.contains("auth=$cookie") == true
    }

    private fun register(request: RecordedRequest, id: String): MockResponse {
        val basic = request.getHeader("Authorization")
        val expected = okhttp3.Credentials.basic("", pin)
        return if (basic == expected) {
            MockResponse().setBody("""{"result":[],"id":$id}""")
                .addHeader("Set-Cookie", "auth=$cookie; Path=/sony/; Max-Age=1209600; Expires=Fri, 01 Jan 2100 00:00:00 GMT")
        } else {
            MockResponse().setResponseCode(401).setBody("""{"error":[401,"Unauthorized"],"id":$id}""")
        }
    }

    private fun error(id: String, code: Int, message: String) =
        MockResponse().setBody("""{"error":[$code,"$message"],"id":$id}""")
}

/** In-memory [CredentialStore]. */
class InMemoryCredentialStore : CredentialStore {
    val values = ConcurrentHashMap<String, ByteArray>()
    override suspend fun get(scope: String, key: String): ByteArray? = values["$scope/$key"]
    override suspend fun put(scope: String, key: String, value: ByteArray) {
        values["$scope/$key"] = value
    }
    override suspend fun remove(scope: String, key: String) {
        values.remove("$scope/$key")
    }
    fun string(scope: String, key: String): String? = values["$scope/$key"]?.decodeToString()
}
