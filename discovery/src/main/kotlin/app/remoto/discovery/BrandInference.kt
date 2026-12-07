package app.remoto.discovery

import app.remoto.core.model.TvBrand
import app.remoto.core.model.TvProtocol

/** Guesses a [TvBrand] from free-text hints (manufacturer, model, names) and, failing that, the protocol. */
object BrandInference {

    // Ordered: TV makers before platform brands, so "TCL Roku TV" → TCL and "Sony Google TV" → SONY.
    private val patterns: List<Pair<TvBrand, Regex>> = listOf(
        TvBrand.SONY to "sony|bravia",
        TvBrand.SAMSUNG to "samsung",
        TvBrand.LG to "\\blg\\b|lge|lg electronics|webos",
        TvBrand.PHILIPS to "philips",
        TvBrand.TCL to "\\btcl\\b",
        TvBrand.HISENSE to "hisense|vidaa",
        TvBrand.XIAOMI to "xiaomi|redmi|\\bmi ?box\\b|\\bmi tv\\b",
        TvBrand.AMAZON to "amazon|fire ?tv|^aft",
        TvBrand.ROKU to "roku",
        TvBrand.SKY to "^sky\\b|\\bsky ?q\\b|\\bsky (uk|italia|deutschland)\\b",
        TvBrand.GOOGLE to "google|chromecast",
    ).map { (brand, pattern) -> brand to Regex(pattern, RegexOption.IGNORE_CASE) }

    private val protocolBrands = mapOf(
        TvProtocol.SONY_BRAVIA to TvBrand.SONY,
        TvProtocol.SAMSUNG_TIZEN to TvBrand.SAMSUNG,
        TvProtocol.LG_WEBOS to TvBrand.LG,
        TvProtocol.ROKU_ECP to TvBrand.ROKU,
        TvProtocol.FIRE_TV to TvBrand.AMAZON,
        TvProtocol.SKY_Q to TvBrand.SKY,
    )

    /** First brand matched in [hints] (checked in order), else `null`. */
    fun fromText(hints: List<String?>): TvBrand? =
        hints.asSequence().filterNotNull().filter { it.isNotBlank() }.firstNotNullOfOrNull { hint ->
            patterns.firstOrNull { (_, regex) -> regex.containsMatchIn(hint.trim()) }?.first
        }

    /** Text hints first, then the brand implied by any of [protocols], else [TvBrand.OTHER]. */
    fun infer(hints: List<String?>, protocols: Collection<TvProtocol>): TvBrand =
        fromText(hints) ?: protocols.firstNotNullOfOrNull { protocolBrands[it] } ?: TvBrand.OTHER
}
