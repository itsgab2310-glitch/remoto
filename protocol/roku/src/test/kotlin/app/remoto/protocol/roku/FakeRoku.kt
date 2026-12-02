package app.remoto.protocol.roku

import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.RecordedRequest
import java.util.concurrent.CopyOnWriteArrayList

/** MockWebServer dispatcher emulating a Roku's ECP server. */
class FakeRoku : Dispatcher() {
    var deviceInfo: String = ROKU_TV_DEVICE_INFO
    var appsXml: String = APPS
    /** Simulates "Control by mobile apps" = Limited: commands answer 403. */
    var limitedMode = false
    var deviceInfoResponse: (() -> MockResponse)? = null
    val calls = CopyOnWriteArrayList<RecordedRequest>()

    val paths: List<String> get() = calls.map { it.path.orEmpty() }
    fun postPaths(): List<String> = calls.filter { it.method == "POST" }.map { it.path.orEmpty() }
    fun deviceInfoCalls(): Int = paths.count { it == "/query/device-info" }

    override fun dispatch(request: RecordedRequest): MockResponse {
        calls += request
        val path = request.path.orEmpty()
        return when {
            request.method == "GET" && path == "/query/device-info" ->
                deviceInfoResponse?.invoke() ?: xml(deviceInfo)
            request.method == "GET" && path == "/query/apps" ->
                if (limitedMode) limited() else xml(appsXml)
            request.method == "POST" && (path.startsWith("/keypress/") || path.startsWith("/keydown/") ||
                path.startsWith("/keyup/") || path.startsWith("/launch/")) ->
                if (limitedMode) limited() else MockResponse()
            else -> MockResponse().setResponseCode(404)
        }
    }

    private fun xml(body: String) = MockResponse().setHeader("Content-Type", "text/xml; charset=\"utf-8\"").setBody(body)

    private fun limited() = MockResponse().setResponseCode(403).setBody("ECP command not allowed in limited mode.")

    companion object {
        val ROKU_TV_DEVICE_INFO = """
            <?xml version="1.0" encoding="UTF-8" ?>
            <device-info>
                <udn>29600009-5406-1005-8080-d83134aabbcc</udn>
                <serial-number>YN00AA123456</serial-number>
                <vendor-name>TCL</vendor-name>
                <model-name>55S425</model-name>
                <model-number>7121X</model-number>
                <friendly-device-name>TV Soggiorno</friendly-device-name>
                <friendly-model-name>TCL•Roku TV</friendly-model-name>
                <is-tv>true</is-tv>
                <is-stick>false</is-stick>
                <supports-wake-on-wlan>true</supports-wake-on-wlan>
                <network-type>wifi</network-type>
                <wifi-mac>d8:31:34:aa:bb:cc</wifi-mac>
                <ethernet-mac>d8:31:34:aa:bb:cd</ethernet-mac>
                <power-mode>PowerOn</power-mode>
                <developer-enabled>false</developer-enabled>
            </device-info>
        """.trimIndent()

        val STICK_DEVICE_INFO = """
            <?xml version="1.0" encoding="UTF-8" ?>
            <device-info>
                <vendor-name>Roku</vendor-name>
                <model-name>Roku Streaming Stick 4K</model-name>
                <user-device-name>Camera</user-device-name>
                <is-tv>false</is-tv>
                <is-stick>true</is-stick>
                <network-type>ethernet</network-type>
                <ethernet-mac>AC-3A-7A-01-02-03</ethernet-mac>
                <power-mode>Headless</power-mode>
            </device-info>
        """.trimIndent()

        val APPS = """
            <?xml version="1.0" encoding="UTF-8" ?>
            <apps>
                <app id="tvinput.hdmi1" type="tvin" version="1.0.0">HDMI 1</app>
                <app id="12" subtype="ndka" type="appl" version="5.1.110">Netflix</app>
                <app id="837" subtype="ndka" type="appl" version="2.21.100">YouTube</app>
                <app id="291097" subtype="rsga" type="appl" version="1.30.2">Disney Plus</app>
                <app id="55555" type="appl" version="3.0.1">RaiPlay</app>
                <app id="31012" type="menu" version="1.9.31">Movies &amp; TV</app>
            </apps>
        """.trimIndent()
    }
}
