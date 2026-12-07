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
    /** Sky Q main boxes and Sky Q Mini answer to this UPnP device type (NDS = the Sky Q middleware maker). */
    const val SKY_Q_CONTROL = "urn:schemas-nds-com:device:SkyControl:2"
    const val SKY_Q_SERVE = "urn:schemas-nds-com:device:SkyServe:2"
    const val ALL = "ssdp:all"

    const val MULTICAST_ADDRESS = "239.255.255.250"
    const val PORT = 1900

    /** Sent in this order on every search round. */
    val SEARCH_TARGETS = listOf(SONY_SCALAR_WEB_API, ROKU_ECP, SAMSUNG_REMOTE, LG_WEBOS, SKY_Q_CONTROL, ALL)

    private val byTarget = mapOf(
        SONY_SCALAR_WEB_API to TvProtocol.SONY_BRAVIA,
        ROKU_ECP to TvProtocol.ROKU_ECP,
        SAMSUNG_REMOTE to TvProtocol.SAMSUNG_TIZEN,
        LG_WEBOS to TvProtocol.LG_WEBOS,
        // Version-less so a future ":3" still matches.
        "urn:schemas-nds-com:device:SkyControl:" to TvProtocol.SKY_Q,
        "urn:schemas-nds-com:device:SkyServe:" to TvProtocol.SKY_Q,
    )

    /** Port a protocol found over SSDP is controlled on, when it differs from the advertised LOCATION (else `null`). */
    fun controlPortFor(protocol: TvProtocol): Int? = when (protocol) {
        TvProtocol.SKY_Q -> SKY_Q_REMOTE_PORT
        else -> null
    }

    /** Sky Q remote-control TCP port (the SSDP LOCATION points at the UPnP server on 49153). */
    const val SKY_Q_REMOTE_PORT = 49160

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
        // Only an http(s) URL on a LAN address literal is used: a hostile responder must not be able to make the app
        // fetch internet hosts, the phone's own loopback services or non-HTTP schemes, or trigger DNS lookups.
        val location = headers["LOCATION"]?.takeIf { it.isNotEmpty() }?.takeIf { lanHostOf(it) != null }
        return SsdpResponse(
            host = location?.let(::lanHostOf) ?: senderAddress,
            location = location,
            st = headers["ST"] ?: headers["NT"],
            usn = headers["USN"],
            server = headers["SERVER"],
        )
    }

    /** Host of [url] when it is an `http`/`https` URL whose host is a private or link-local IP literal; else `null`. */
    private fun lanHostOf(url: String): String? {
        val uri = runCatching { URI(url) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase()
        if (scheme != "http" && scheme != "https") return null
        val host = uri.host?.takeIf { it.isNotEmpty() } ?: return null
        return host.takeIf { isLanAddressLiteral(it) }
    }

    /**
     * True for IPv4 literals in 10/8, 172.16/12, 192.168/16, 169.254/16 (link-local), and IPv6 ULA (fc00::/7) or
     * link-local (fe80::/10) literals. Never resolves names.
     */
    internal fun isLanAddressLiteral(host: String): Boolean {
        val ipv4 = IPV4.matchEntire(host)
        if (ipv4 != null) {
            val o = ipv4.groupValues.drop(1).map { it.toInt() }
            if (o.any { it > 255 }) return false
            return o[0] == 10 ||
                (o[0] == 172 && o[1] in 16..31) ||
                (o[0] == 192 && o[1] == 168) ||
                (o[0] == 169 && o[1] == 254)
        }
        val v6 = host.removePrefix("[").removeSuffix("]").lowercase()
        if (!v6.contains(':') || !IPV6_CHARS.matches(v6)) return false
        val first = v6.substringBefore(':').ifEmpty { return false }.toIntOrNull(16) ?: return false
        return (first and 0xFE00) == 0xFC00 || (first and 0xFFC0) == 0xFE80
    }

    private val IPV4 = Regex("""(\d{1,3})\.(\d{1,3})\.(\d{1,3})\.(\d{1,3})""")
    private val IPV6_CHARS = Regex("[0-9a-z:.%]+")
}
