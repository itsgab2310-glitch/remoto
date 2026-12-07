package app.remoto.feature.brand

import app.remoto.core.model.DiscoveredTv
import app.remoto.core.model.TvBrand
import app.remoto.core.model.TvProtocol

/** Which one-time setup checklist a brand needs before scanning. */
enum class SetupKind { SONY, GOOGLE_TV, FIRE_TV, SAMSUNG, LG, ROKU, SKY, GENERIC }

/**
 * A tile of the "Che TV hai?" picker.
 *
 * @property protocols protocols a TV of this brand answers to; discovery results are filtered on these.
 *   Empty means "anything" ([OTHER]).
 * @property preferredBrands TVs whose detected brand is one of these are listed first.
 * @property available `false` for brands whose protocol ships in a future update ("in arrivo").
 */
enum class BrandChoice(
    val protocols: Set<TvProtocol>,
    val preferredBrands: Set<TvBrand>,
    val setup: SetupKind,
    val available: Boolean = true,
) {
    SONY(setOf(TvProtocol.ANDROID_TV_REMOTE_V2, TvProtocol.SONY_BRAVIA), setOf(TvBrand.SONY), SetupKind.SONY),
    SAMSUNG(setOf(TvProtocol.SAMSUNG_TIZEN), setOf(TvBrand.SAMSUNG), SetupKind.SAMSUNG),
    LG(setOf(TvProtocol.LG_WEBOS), setOf(TvBrand.LG), SetupKind.LG),
    SKY(setOf(TvProtocol.SKY_Q), setOf(TvBrand.SKY), SetupKind.SKY),
    GOOGLE(setOf(TvProtocol.ANDROID_TV_REMOTE_V2), setOf(TvBrand.GOOGLE), SetupKind.GOOGLE_TV),
    FIRE_TV(setOf(TvProtocol.FIRE_TV), setOf(TvBrand.AMAZON), SetupKind.FIRE_TV),
    ROKU(setOf(TvProtocol.ROKU_ECP), setOf(TvBrand.ROKU), SetupKind.ROKU),
    PHILIPS(setOf(TvProtocol.ANDROID_TV_REMOTE_V2), setOf(TvBrand.PHILIPS), SetupKind.GOOGLE_TV),
    TCL(setOf(TvProtocol.ANDROID_TV_REMOTE_V2), setOf(TvBrand.TCL), SetupKind.GOOGLE_TV),
    HISENSE(setOf(TvProtocol.ANDROID_TV_REMOTE_V2), setOf(TvBrand.HISENSE), SetupKind.GOOGLE_TV),
    XIAOMI(setOf(TvProtocol.ANDROID_TV_REMOTE_V2), setOf(TvBrand.XIAOMI), SetupKind.GOOGLE_TV),
    OTHER(emptySet(), emptySet(), SetupKind.GENERIC),
    ;

    /** `true` when [tv] speaks one of this brand's protocols (always for [OTHER]). */
    fun matches(tv: DiscoveredTv): Boolean =
        protocols.isEmpty() || tv.protocol in protocols || tv.secondaryProtocols.any { it in protocols }

    companion object {
        /** Brands that can be set up today, in tile order. */
        val supported: List<BrandChoice> get() = entries.filter { it.available && it != OTHER }

        /** Brands shown as "in arrivo". */
        val comingSoon: List<BrandChoice> get() = entries.filterNot { it.available }

        /** Lenient lookup of a navigation argument; unknown keys fall back to [OTHER]. */
        fun fromKey(key: String?): BrandChoice = entries.firstOrNull { it.name == key } ?: OTHER
    }
}

/** Scan results split for a chosen brand: [matching] first (preferred brand on top), the rest in [others]. */
data class BrandScanResult(val matching: List<DiscoveredTv>, val others: List<DiscoveredTv>)

/** Pure brand → discovery filter (unit tested). Order inside each group is otherwise preserved. */
object BrandFilter {
    fun split(choice: BrandChoice, tvs: List<DiscoveredTv>): BrandScanResult {
        val (matching, others) = tvs.partition(choice::matches)
        val sorted = matching.sortedBy { if (it.brand in choice.preferredBrands) 0 else 1 }
        return BrandScanResult(sorted, others)
    }
}
