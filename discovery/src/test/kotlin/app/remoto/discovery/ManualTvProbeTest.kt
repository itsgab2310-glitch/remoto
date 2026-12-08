package app.remoto.discovery

import app.remoto.core.model.DiscoverySource
import app.remoto.core.model.TvBrand
import app.remoto.core.model.TvProtocol
import app.remoto.discovery.manual.ManualTvProbe
import app.remoto.discovery.net.HttpResult
import app.remoto.discovery.net.LocalHttpClient
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.Test

class ManualTvProbeTest {

    private class FakeHttp(private val routes: Map<String, HttpResult>) : LocalHttpClient {
        val posts = mutableListOf<Pair<String, String>>()
        override suspend fun get(url: String, timeoutMs: Int) = routes["GET $url"]
        override suspend fun post(url: String, body: String, contentType: String, timeoutMs: Int): HttpResult? {
            posts += url to body
            return routes["POST $url"]
        }
    }

    private fun probe(openPorts: Set<Int>, http: LocalHttpClient = FakeHttp(emptyMap())) =
        ManualTvProbe(prober = { _, port, _ -> port in openPorts }, http = http)

    @Test
    fun `Sony Google TV answers on Android TV ports and the Bravia API`() = runTest {
        val http = FakeHttp(
            mapOf(
                "POST http://192.168.1.40/sony/system" to HttpResult(
                    200,
                    """{"result":[{"productCategory":"tv","productName":"BRAVIA","modelName":"XR-55A80L","serverName":"","interfaceVersion":"6.1.0"}],"id":1}""",
                ),
            ),
        )
        val result = probe(setOf(6466, 6467, 80), http).probe(" 192.168.1.40 ").single()
        assertThat(result.protocol).isEqualTo(TvProtocol.ANDROID_TV_REMOTE_V2)
        assertThat(result.secondaryProtocols).containsExactly(TvProtocol.SONY_BRAVIA)
        assertThat(result.port).isEqualTo(6466)
        assertThat(result.brand).isEqualTo(TvBrand.SONY)
        assertThat(result.model).isEqualTo("XR-55A80L")
        assertThat(result.name).isEqualTo("BRAVIA XR-55A80L")
        assertThat(result.source).isEqualTo(DiscoverySource.MANUAL)
        assertThat(http.posts.single().second).contains("getInterfaceInformation")
    }

    @Test
    fun `Roku is identified from its ECP description`() = runTest {
        val http = FakeHttp(
            mapOf("GET http://10.0.0.7:8060/" to HttpResult(200, "<root><device><friendlyName>Bedroom Roku</friendlyName><manufacturer>Roku</manufacturer><modelName>Roku Ultra</modelName></device></root>")),
        )
        val result = probe(emptySet(), http).probe("10.0.0.7").single()
        assertThat(result.protocol).isEqualTo(TvProtocol.ROKU_ECP)
        assertThat(result.name).isEqualTo("Bedroom Roku")
        assertThat(result.port).isEqualTo(8060)
        assertThat(result.brand).isEqualTo(TvBrand.ROKU)
    }

    @Test
    fun `Samsung via REST info or just open ports`() = runTest {
        val http = FakeHttp(mapOf("GET http://10.0.0.8:8001/api/v2/" to HttpResult(200, """{"device":{"modelName":"QE55Q80TATXZT","name":"[TV] Samsung Q80"},"name":"[TV] Samsung Q80"}""")))
        val rest = probe(emptySet(), http).probe("10.0.0.8").single()
        assertThat(rest.protocol).isEqualTo(TvProtocol.SAMSUNG_TIZEN)
        assertThat(rest.model).isEqualTo("QE55Q80TATXZT")
        assertThat(rest.name).isEqualTo("[TV] Samsung Q80")

        val portsOnly = probe(setOf(8002)).probe("10.0.0.8").single()
        assertThat(portsOnly.protocol).isEqualTo(TvProtocol.SAMSUNG_TIZEN)
        assertThat(portsOnly.brand).isEqualTo(TvBrand.SAMSUNG)
    }

    @Test
    fun `LG from webOS ports`() = runTest {
        val result = probe(setOf(3001)).probe("10.0.0.9").single()
        assertThat(result.protocol).isEqualTo(TvProtocol.LG_WEBOS)
        assertThat(result.brand).isEqualTo(TvBrand.LG)
        assertThat(result.name).isEqualTo("10.0.0.9")
    }

    @Test
    fun `Sky Q from its REST system information`() = runTest {
        val http = FakeHttp(
            mapOf(
                "GET http://192.168.1.60:9006/as/system/information" to HttpResult(
                    200,
                    """{"activeStandby":false,"deviceType":"GATEWAYSTB","hardwareName":"Falcon","manufacturer":"Sky","modelNumber":"Q200"}""",
                ),
            ),
        )
        val result = probe(setOf(49160), http).probe("192.168.1.60").single()
        assertThat(result.protocol).isEqualTo(TvProtocol.SKY_Q)
        assertThat(result.brand).isEqualTo(TvBrand.SKY)
        assertThat(result.port).isEqualTo(49160)
        assertThat(result.model).isEqualTo("Q200")
        assertThat(result.name).isEqualTo("Sky Q Falcon")
    }

    @Test
    fun `Sky Q from the remote port alone`() = runTest {
        val result = probe(setOf(49160)).probe("192.168.1.61").single()
        assertThat(result.protocol).isEqualTo(TvProtocol.SKY_Q)
        assertThat(result.brand).isEqualTo(TvBrand.SKY)
        assertThat(result.port).isEqualTo(49160)
        assertThat(result.name).isEqualTo("Sky Q")
    }

    @Test
    fun `a non-Sky answer on 9006 is ignored`() = runTest {
        val http = FakeHttp(mapOf("GET http://192.168.1.62:9006/as/system/information" to HttpResult(200, "<html>router</html>")))
        assertThat(probe(emptySet(), http).probe("192.168.1.62")).isEmpty()
    }

    @Test
    fun `nothing answering yields no candidate`() = runTest {
        val http = FakeHttp(mapOf("POST http://10.0.0.10/sony/system" to HttpResult(404, "")))
        assertThat(probe(setOf(80), http).probe("10.0.0.10")).isEmpty()
    }

    @Test(expected = IllegalArgumentException::class)
    fun `rejects non-IP input`() = runTest {
        probe(emptySet()).probe("living-room-tv")
    }

    @Test
    fun `normalizes typed addresses`() {
        assertThat(ManualTvProbe.normalizeHost("http://192.168.001.040:8060/query")).isEqualTo("192.168.1.40")
        assertThat(ManualTvProbe.normalizeHost("192.168.1.256")).isNull()
        assertThat(ManualTvProbe.normalizeHost("")).isNull()
    }
}
