package app.remoto.discovery

import app.remoto.core.model.DiscoverySource
import app.remoto.core.model.TvProtocol

/**
 * One raw observation about a host, from a single discovery mechanism. [DeviceMerger] folds all records of a
 * host into one [app.remoto.core.model.DiscoveredTv].
 *
 * @property protocol a controllable protocol, or `null` for metadata-only records (Cast TXT, UPnP description).
 * @property namePriority how trustworthy [name] is as a user-facing name; higher wins (see [NamePriority]).
 */
data class DiscoveryRecord(
    val host: String,
    val protocol: TvProtocol?,
    val source: DiscoverySource,
    val port: Int? = null,
    val name: String? = null,
    val model: String? = null,
    val manufacturer: String? = null,
    val namePriority: Int = NamePriority.LOW,
)

/** Values for [DiscoveryRecord.namePriority]. */
object NamePriority {
    /** Technical or generic names (probe results, fallback names). */
    const val LOW = 0
    /** UPnP `friendlyName`. */
    const val UPNP = 1
    /** mDNS service instance name (usually the device name). */
    const val MDNS = 2
    /** Google Cast `fn`: the name the user gave the TV. */
    const val CAST = 3
}
