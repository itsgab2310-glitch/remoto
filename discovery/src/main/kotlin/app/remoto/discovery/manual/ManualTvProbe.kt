package app.remoto.discovery.manual

import app.remoto.core.model.DiscoveredTv
import app.remoto.core.model.DiscoverySource
import app.remoto.core.model.TvProtocol
import app.remoto.discovery.DeviceMerger
import app.remoto.discovery.DiscoveryRecord
import app.remoto.discovery.NamePriority
import app.remoto.discovery.net.LocalHttpClient
import app.remoto.discovery.net.PortProber
import app.remoto.discovery.ssdp.DeviceDescriptionParser
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import javax.inject.Inject

/**
 * Identifies a TV at an IPv4 address the user typed by probing well-known ports and endpoints in parallel:
 * Android TV (6466/6467), Sony Bravia REST (`POST /sony/system getInterfaceInformation` on 80),
 * Roku ECP (8060), Samsung Tizen (8001/8002), LG webOS (3000/3001) and Sky Q (`/as/system/information` on 9006,
 * else the remote port 49160).
 */
class ManualTvProbe @Inject constructor(
    private val prober: PortProber,
    private val http: LocalHttpClient,
) {
    /** Per-request timeout; all probes run concurrently. */
    private val timeoutMs = DEFAULT_TIMEOUT_MS

    /**
     * @return the merged candidate (primary + secondary protocols), or an empty list if nothing answered.
     * @throws IllegalArgumentException if [input] is not an IPv4 address (see [normalizeHost]).
     */
    suspend fun probe(input: String): List<DiscoveredTv> {
        val host = requireNotNull(normalizeHost(input)) { "Not an IPv4 address: $input" }
        val records = coroutineScope {
            listOf(
                async { androidTv(host) },
                async { sony(host) },
                async { roku(host) },
                async { samsung(host) },
                async { lg(host) },
                async { skyQ(host) },
            ).awaitAll().filterNotNull()
        }
        return DeviceMerger.merge(records)
    }

    private suspend fun anyOpen(host: String, vararg ports: Int) = coroutineScope {
        ports.map { port -> async { prober.isOpen(host, port, timeoutMs) } }.awaitAll().any { it }
    }

    private fun record(host: String, protocol: TvProtocol, port: Int? = null, name: String? = null, model: String? = null, manufacturer: String? = null) =
        DiscoveryRecord(host, protocol, DiscoverySource.MANUAL, port, name, model, manufacturer, NamePriority.LOW)

    private suspend fun androidTv(host: String) =
        if (anyOpen(host, ANDROID_TV_REMOTE_PORT, ANDROID_TV_PAIRING_PORT)) record(host, TvProtocol.ANDROID_TV_REMOTE_V2, port = ANDROID_TV_REMOTE_PORT) else null

    private suspend fun sony(host: String): DiscoveryRecord? {
        val response = http.post("http://$host/sony/system", SONY_INTERFACE_REQUEST, "application/json", timeoutMs) ?: return null
        if (response.code != 200 || !response.body.contains("\"result\"")) return null
        return record(
            host,
            TvProtocol.SONY_BRAVIA,
            name = jsonString(response.body, "productName")?.let { product -> listOfNotNull(product, jsonString(response.body, "modelName")).joinToString(" ") },
            model = jsonString(response.body, "modelName"),
            manufacturer = "Sony",
        )
    }

    private suspend fun roku(host: String): DiscoveryRecord? {
        val response = http.get("http://$host:$ROKU_PORT/", timeoutMs) ?: return null
        if (response.code != 200) return null
        val description = DeviceDescriptionParser.parse(response.body)
        return record(host, TvProtocol.ROKU_ECP, port = ROKU_PORT, name = description?.friendlyName, model = description?.modelName, manufacturer = description?.manufacturer)
    }

    private suspend fun samsung(host: String): DiscoveryRecord? {
        val info = http.get("http://$host:$SAMSUNG_PORT/api/v2/", timeoutMs)?.takeIf { it.code == 200 }
        if (info != null) {
            return record(host, TvProtocol.SAMSUNG_TIZEN, name = jsonString(info.body, "name"), model = jsonString(info.body, "modelName"), manufacturer = "Samsung")
        }
        return if (anyOpen(host, SAMSUNG_PORT, SAMSUNG_TLS_PORT)) record(host, TvProtocol.SAMSUNG_TIZEN, manufacturer = "Samsung") else null
    }

    private suspend fun lg(host: String) =
        if (anyOpen(host, LG_PORT, LG_TLS_PORT)) record(host, TvProtocol.LG_WEBOS, manufacturer = "LG") else null

    private suspend fun skyQ(host: String): DiscoveryRecord? {
        val info = http.get("http://$host:$SKY_Q_INFO_PORT/as/system/information", timeoutMs)
            ?.takeIf { it.code == 200 && (it.body.contains("\"activeStandby\"") || it.body.contains("\"deviceType\"")) }
        if (info != null) {
            val model = jsonString(info.body, "modelNumber") ?: jsonString(info.body, "hardwareModel")
            return record(
                host,
                TvProtocol.SKY_Q,
                port = SKY_Q_REMOTE_PORT,
                name = listOfNotNull("Sky Q", jsonString(info.body, "hardwareName")).joinToString(" "),
                model = model,
                manufacturer = "Sky",
            )
        }
        return if (anyOpen(host, SKY_Q_REMOTE_PORT)) record(host, TvProtocol.SKY_Q, port = SKY_Q_REMOTE_PORT, name = "Sky Q", manufacturer = "Sky") else null
    }

    companion object {
        const val DEFAULT_TIMEOUT_MS = 1_500
        const val SKY_Q_REMOTE_PORT = 49160
        const val SKY_Q_INFO_PORT = 9006
        const val ANDROID_TV_REMOTE_PORT = 6466
        const val ANDROID_TV_PAIRING_PORT = 6467
        const val ROKU_PORT = 8060
        const val SAMSUNG_PORT = 8001
        const val SAMSUNG_TLS_PORT = 8002
        const val LG_PORT = 3000
        const val LG_TLS_PORT = 3001
        internal const val SONY_INTERFACE_REQUEST =
            """{"method":"getInterfaceInformation","id":1,"params":[],"version":"1.0"}"""

        private val ipv4 = Regex("""^(\d{1,3})\.(\d{1,3})\.(\d{1,3})\.(\d{1,3})$""")

        /** Accepts `192.168.1.40`, ` 192.168.1.40 `, `http://192.168.1.40/`, `192.168.1.40:8060`; else `null`. */
        fun normalizeHost(input: String): String? {
            val bare = input.trim().substringAfter("://").substringBefore('/').substringBefore(':')
            val match = ipv4.matchEntire(bare) ?: return null
            val octets = match.groupValues.drop(1).map { it.toInt() }
            if (octets.any { it > 255 }) return null
            return octets.joinToString(".")
        }

        /** Extracts a top-level-ish JSON string field without a JSON library. */
        internal fun jsonString(json: String, field: String): String? =
            Regex(""""${Regex.escape(field)}"\s*:\s*"((?:[^"\\]|\\.)*)"""").find(json)?.groupValues?.get(1)
                ?.replace("\\\"", "\"")?.replace("\\/", "/")?.replace("\\\\", "\\")
                ?.trim()?.takeIf(String::isNotEmpty)
    }
}
