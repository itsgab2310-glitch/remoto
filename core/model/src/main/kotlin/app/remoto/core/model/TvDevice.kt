package app.remoto.core.model

/** Communication protocol spoken by a TV. One [TvController] adapter exists per protocol. */
enum class TvProtocol {
    SAMSUNG_TIZEN,
    LG_WEBOS,
    ANDROID_TV_REMOTE_V2,
    ROKU_ECP,
    SONY_BRAVIA,
    FIRE_TV,
    /** Sky Q satellite/IPTV boxes (Sky Italia, UK…): unofficial remote protocol on TCP 49160. */
    SKY_Q,
}

enum class TvBrand { SAMSUNG, LG, SONY, ROKU, AMAZON, GOOGLE, PHILIPS, TCL, HISENSE, XIAOMI, SKY, OTHER }

/** A TV the user has saved (persisted in Room by `core:data`). */
data class TvDevice(
    /** Stable, app-generated identifier (UUID string). */
    val id: String,
    val name: String,
    val host: String,
    val protocol: TvProtocol,
    val brand: TvBrand = TvBrand.OTHER,
    /** Protocol-specific port; `null` means the adapter's default. */
    val port: Int? = null,
    /** `AA:BB:CC:DD:EE:FF`, used for Wake-on-LAN. */
    val macAddress: String? = null,
    val model: String? = null,
    /** Key of the icon the user picked (e.g. "tv", "living_room", "bedroom"). */
    val iconKey: String = "tv",
    /**
     * Other protocols the same physical TV answers to, in order of preference.
     * A Sony Google TV speaks both [TvProtocol.ANDROID_TV_REMOTE_V2] and [TvProtocol.SONY_BRAVIA].
     */
    val secondaryProtocols: List<TvProtocol> = emptyList(),
    val lastConnectedAt: Long? = null,
)

enum class DiscoverySource { MDNS, SSDP, MANUAL }

/** A TV found on the local network that is not necessarily saved yet. */
data class DiscoveredTv(
    val name: String,
    val host: String,
    val protocol: TvProtocol,
    val brand: TvBrand = TvBrand.OTHER,
    val port: Int? = null,
    val model: String? = null,
    val macAddress: String? = null,
    val source: DiscoverySource,
    /** Other protocols the same TV answered to during discovery (see [TvDevice.secondaryProtocols]). */
    val secondaryProtocols: List<TvProtocol> = emptyList(),
)
