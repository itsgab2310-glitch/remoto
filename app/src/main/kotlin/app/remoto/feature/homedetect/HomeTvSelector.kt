package app.remoto.feature.homedetect

import app.remoto.core.model.TvDevice
import app.remoto.core.model.TvProtocol
import java.security.MessageDigest

/**
 * Pure decisions of the "home TV auto-detect": which saved TVs to probe and which one to switch to.
 */
object HomeTvSelector {

    /** At most this many TVs are probed at once. */
    const val MAX_PROBES = 8

    /**
     * Saved TVs worth probing, most promising first: the [selectedId] TV, then TVs last seen on [network], then TVs
     * never seen anywhere, then the rest; ties by most recent connection.
     */
    fun probeOrder(selectedId: String?, saved: List<TvDevice>, network: String?, lastSeen: Map<String, String>): List<TvDevice> =
        saved.sortedWith(
            compareBy<TvDevice> { if (it.id == selectedId) 0 else 1 }
                .thenBy { rank(it, network, lastSeen) }
                .thenByDescending { it.lastConnectedAt ?: Long.MIN_VALUE },
        ).take(MAX_PROBES)

    /**
     * The TV to switch to, or `null` to stay.
     *
     * Stays when the selected TV answered, or when no other saved TV did. Otherwise picks a reachable TV, preferring
     * those last seen on the current [network], then the most recently used.
     */
    fun choose(
        selectedId: String?,
        saved: List<TvDevice>,
        reachableIds: Set<String>,
        network: String?,
        lastSeen: Map<String, String>,
    ): TvDevice? {
        if (selectedId != null && selectedId in reachableIds) return null
        return saved
            .filter { it.id != selectedId && it.id in reachableIds }
            .sortedWith(compareBy<TvDevice> { rank(it, network, lastSeen) }.thenByDescending { it.lastConnectedAt ?: Long.MIN_VALUE })
            .firstOrNull()
    }

    /** 0 = seen on this network, 1 = never seen, 2 = seen elsewhere. */
    private fun rank(tv: TvDevice, network: String?, lastSeen: Map<String, String>): Int {
        val seen = lastSeen[tv.id]
        return when {
            network != null && seen == network -> 0
            seen == null -> 1
            else -> 2
        }
    }

    /** TCP port answering on [device] while it is on (the adapter's default when the device has none). */
    fun probePort(device: TvDevice): Int = device.port ?: when (device.protocol) {
        TvProtocol.ANDROID_TV_REMOTE_V2 -> 6466
        TvProtocol.SONY_BRAVIA -> 80
        TvProtocol.FIRE_TV -> 5555
        TvProtocol.SAMSUNG_TIZEN -> 8001
        TvProtocol.LG_WEBOS -> 3000
        TvProtocol.ROKU_ECP -> 8060
        TvProtocol.SKY_Q -> 49160
    }

    /**
     * Opaque fingerprint of an IPv4 network: its subnet (address masked by [prefixLength]) plus the [gateway].
     * Hashed so nothing readable about the network is stored. `null` when the address is not IPv4.
     */
    fun fingerprint(address: String, prefixLength: Int, gateway: String?): String? {
        val ip = ipv4ToInt(address) ?: return null
        val prefix = prefixLength.coerceIn(0, 32)
        val mask = if (prefix == 0) 0 else (-1 shl (32 - prefix))
        val subnet = intToIpv4(ip and mask)
        val raw = "$subnet/$prefix|${gateway?.takeIf { ipv4ToInt(it) != null } ?: "-"}"
        val digest = MessageDigest.getInstance("SHA-256").digest(raw.toByteArray())
        return digest.take(8).joinToString("") { "%02x".format(it.toInt() and 0xFF) }
    }

    private fun ipv4ToInt(text: String): Int? {
        val parts = text.trim().split('.')
        if (parts.size != 4) return null
        var value = 0
        for (part in parts) {
            val n = part.toIntOrNull()?.takeIf { it in 0..255 } ?: return null
            value = (value shl 8) or n
        }
        return value
    }

    private fun intToIpv4(value: Int): String = (3 downTo 0).joinToString(".") { ((value shr (it * 8)) and 0xFF).toString() }
}
