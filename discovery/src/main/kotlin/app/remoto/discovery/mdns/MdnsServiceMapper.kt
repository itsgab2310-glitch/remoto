package app.remoto.discovery.mdns

import app.remoto.core.model.DiscoverySource
import app.remoto.core.model.TvProtocol
import app.remoto.discovery.DiscoveryRecord
import app.remoto.discovery.NamePriority

/** A resolved DNS-SD service instance. */
data class MdnsService(
    /** Type as requested, e.g. `_androidtvremote2._tcp`. */
    val type: String,
    val name: String,
    val host: String,
    val port: Int,
    val txt: Map<String, String>,
)

/** DNS-SD service types Remoto browses for, and how each maps to a [DiscoveryRecord]. */
object MdnsServiceMapper {
    const val ANDROID_TV_REMOTE = "_androidtvremote2._tcp"
    const val GOOGLE_CAST = "_googlecast._tcp"
    const val FIRE_TV = "_amzn-wplay._tcp"

    val SERVICE_TYPES = listOf(ANDROID_TV_REMOTE, GOOGLE_CAST, FIRE_TV)

    private val decimalEscape = Regex("""\\(\d{3})""")

    fun toRecord(service: MdnsService): DiscoveryRecord? {
        val name = unescape(service.name)
        return when (normalizeType(service.type)) {
            ANDROID_TV_REMOTE -> DiscoveryRecord(
                host = service.host,
                protocol = TvProtocol.ANDROID_TV_REMOTE_V2,
                source = DiscoverySource.MDNS,
                port = service.port.takeIf { it > 0 },
                name = name,
                namePriority = NamePriority.MDNS,
            )
            // Cast is not a remote protocol here: it only enriches the TV's name and model.
            GOOGLE_CAST -> DiscoveryRecord(
                host = service.host,
                protocol = null,
                source = DiscoverySource.MDNS,
                name = service.txt["fn"],
                model = service.txt["md"],
                namePriority = NamePriority.CAST,
            )
            FIRE_TV -> DiscoveryRecord(
                host = service.host,
                protocol = TvProtocol.FIRE_TV,
                source = DiscoverySource.MDNS,
                name = service.txt["n"] ?: name,
                manufacturer = "Amazon",
                namePriority = if (service.txt["n"] != null) NamePriority.MDNS else NamePriority.LOW,
            )
            else -> null
        }
    }

    /** `._googlecast._tcp.local.` → `_googlecast._tcp`. */
    fun normalizeType(type: String): String = type.trim('.').removeSuffix(".local").trim('.')

    /** DNS-SD `\032`-style decimal escapes → characters. */
    fun unescape(name: String): String = decimalEscape.replace(name) { it.groupValues[1].toInt().toChar().toString() }
}
