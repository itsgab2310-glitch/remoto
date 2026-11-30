package app.remoto.discovery.ssdp

import app.remoto.core.model.TvProtocol
import java.net.URI

/** A parsed SSDP `M-SEARCH` response (or `NOTIFY`). */
data class SsdpResponse(
    val host: String,
    val location: String?,
    val st: String?,
    val usn: String?,
    val server: String?,
)

/** SSDP search targets Remoto looks for, and how they map to protocols. */
object SsdpTargets {
    const val SONY_SCALAR_WEB_API = "urn:schemas-sony-com:service:ScalarWebAPI:1"
    const val ROKU_ECP = "roku:ecp"
    const val SAMSUNG_REMOTE = "urn:samsung.com:device:RemoteControlReceiver:1"
    const val LG_WEBOS = "urn:lge-com:service:webos-second-screen:1"
    const val ALL = "ssdp:all"

    const val MULTICAST_ADDRESS = "239.255.255.250"
    const val PORT = 1900

    /** Sent in this order on every search round. */
    val SEARCH_TARGETS = listOf(SONY_SCALAR_WEB_API, ROKU_ECP, SAMSUNG_REMOTE, LG_WEBOS, ALL)

    private val byTarget = mapOf(
        SONY_SCALAR_WEB_API to TvProtocol.SONY_BRAVIA,
        ROKU_ECP to TvProtocol.ROKU_ECP,
        SAMSUNG_REMOTE to TvProtocol.SAMSUNG_TIZEN,
        LG_WEBOS to TvProtocol.LG_WEBOS,
    )

    /** UPnP types whose descriptions are worth fetching for names even though they map to no protocol. */
    private val enrichmentHints = listOf("dial-multiscreen-org", "MediaRenderer")

    /** Protocol advertised by [response] (matched against ST, then USN), or `null`. */
    fun protocolFor(response: SsdpResponse): TvProtocol? =
        listOfNotNull(response.st, response.usn).firstNotNullOfOrNull { field ->
            byTarget.entries.firstOrNull { field.contains(it.key, ignoreCase = true) }?.value
        }

    /** Whether [response]'s description XML may carry a useful TV name/model. */
    fun worthDescribing(response: SsdpResponse): Boolean =
        protocolFor(response) != null ||
            enrichmentHints.any { hint -> response.st?.contains(hint, ignoreCase = true) == true }

    /** The `M-SEARCH` datagram for [st]. */
    fun searchMessage(st: String, mxSeconds: Int = 2): String =
        "M-SEARCH * HTTP/1.1\r\n" +
            "HOST: $MULTICAST_ADDRESS:$PORT\r\n" +
            "MAN: \"ssdp:discover\"\r\n" +
            "MX: $mxSeconds\r\n" +
            "ST: $st\r\n" +
            "USER-AGENT: Android UPnP/1.1 Remoto/1.0\r\n\r\n"
}

/** Parses raw SSDP datagrams. */
object SsdpResponseParser {

    /**
     * @param senderAddress the datagram's source IP, used when `LOCATION` is missing or unparsable.
     * @return `null` for anything that is not a `200 OK` search response or a `NOTIFY ssdp:alive`.
     */
    fun parse(datagram: String, senderAddress: String): SsdpResponse? {
        val lines = datagram.split("\r\n", "\n")
        val status = lines.firstOrNull()?.trim() ?: return null
        val headers = lines.drop(1).mapNotNull { line ->
            val colon = line.indexOf(':')
            if (colon <= 0) null else line.substring(0, colon).trim().uppercase() to line.substring(colon + 1).trim()
        }.toMap()
        val isSearchResponse = status.startsWith("HTTP/1.", ignoreCase = true) && status.split(' ').getOrNull(1) == "200"
        val isAlive = status.startsWith("NOTIFY", ignoreCase = true) &&
            headers["NTS"].equals("ssdp:alive", ignoreCase = true)
        if (!isSearchResponse && !isAlive) return null
        val location = headers["LOCATION"]?.takeIf { it.isNotEmpty() }
        return SsdpResponse(
            host = location?.let(::hostOf) ?: senderAddress,
            location = location,
            st = headers["ST"] ?: headers["NT"],
            usn = headers["USN"],
            server = headers["SERVER"],
        )
    }

    private fun hostOf(url: String): String? = runCatching { URI(url).host }.getOrNull()?.takeIf { it.isNotEmpty() }
}
