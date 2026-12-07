package app.remoto.discovery

import app.remoto.core.model.DiscoveredTv
import app.remoto.core.model.TvProtocol

/** Groups [DiscoveryRecord]s by host into one [DiscoveredTv] per physical TV. */
object DeviceMerger {

    /** Preferred primary protocol when one host speaks several. */
    val PROTOCOL_PREFERENCE: List<TvProtocol> = listOf(
        TvProtocol.ANDROID_TV_REMOTE_V2,
        TvProtocol.SONY_BRAVIA,
        TvProtocol.FIRE_TV,
        TvProtocol.SAMSUNG_TIZEN,
        TvProtocol.LG_WEBOS,
        TvProtocol.ROKU_ECP,
        TvProtocol.SKY_Q,
    )

    /** Hosts with only metadata records are dropped. Result is sorted by name, then host. */
    fun merge(records: Collection<DiscoveryRecord>): List<DiscoveredTv> =
        records.groupBy { normalizeHost(it.host) }
            .mapNotNull { (host, group) -> mergeHost(host, group) }
            .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER, DiscoveredTv::name).thenBy { it.host })

    private fun mergeHost(host: String, group: List<DiscoveryRecord>): DiscoveredTv? {
        val protocols = group.mapNotNull { it.protocol }.distinct().sortedBy(::rank)
        val primary = protocols.firstOrNull() ?: return null
        val primaryRecord = group.filter { it.protocol == primary }.let { recs -> recs.firstOrNull { it.port != null } ?: recs.first() }
        val named = group.filter { !it.name.isNullOrBlank() }
        val name = named.maxWithOrNull(compareBy<DiscoveryRecord> { it.namePriority }.thenBy { if (it.protocol == primary) 1 else 0 })
            ?.name?.trim()
        val model = group.firstNotNullOfOrNull { it.model?.trim()?.takeIf(String::isNotEmpty) }
        val manufacturers = group.map { it.manufacturer }
        return DiscoveredTv(
            name = name ?: model ?: host,
            host = host,
            protocol = primary,
            brand = BrandInference.infer(manufacturers + group.map { it.model } + named.map { it.name }, protocols),
            port = primaryRecord.port,
            model = model,
            macAddress = null,
            source = primaryRecord.source,
            secondaryProtocols = protocols.drop(1),
        )
    }

    private fun rank(protocol: TvProtocol) = PROTOCOL_PREFERENCE.indexOf(protocol).let { if (it < 0) Int.MAX_VALUE else it }

    /** Lower-cases and strips IPv6 brackets / zone ids so the same TV seen by different scanners matches. */
    internal fun normalizeHost(host: String): String =
        host.trim().removePrefix("[").removeSuffix("]").substringBefore('%').lowercase()
}
