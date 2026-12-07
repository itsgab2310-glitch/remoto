package app.remoto.feature.pairing

import app.remoto.core.connection.CompositeTvController
import app.remoto.core.connection.WakeOnLan
import app.remoto.core.model.ConnectionState
import app.remoto.core.model.TvController
import app.remoto.core.model.TvException
import app.remoto.protocol.bravia.BraviaController
import app.remoto.protocol.lg.LgWebOsController
import app.remoto.protocol.roku.RokuController
import app.remoto.protocol.samsung.SamsungController
import app.remoto.protocol.skyq.SkyQController
import javax.inject.Inject

/** Learns a TV's MAC address (for Wake-on-LAN) from a connected controller, when its protocol can tell. */
fun interface MacAddressFetcher {
    /** Canonical `AA:BB:CC:DD:EE:FF`, or `null` when unknown. Never throws [TvException]. */
    suspend fun fetch(controller: TvController): String?
}

/**
 * Asks any connected controller whose protocol reports a MAC (Sony Bravia, Samsung, LG, Roku, Sky Q),
 * directly or inside a [CompositeTvController].
 */
class BraviaMacAddressFetcher @Inject constructor() : MacAddressFetcher {
    override suspend fun fetch(controller: TvController): String? {
        val candidates = (controller as? CompositeTvController)?.controllers ?: listOf(controller)
        return candidates
            .filter { it.connectionState.value == ConnectionState.Connected }
            .firstNotNullOfOrNull { tv ->
                try {
                    tv.reportedMacAddress()?.let(WakeOnLan::normalizeMac)
                } catch (_: TvException) {
                    null
                }
            }
    }
}

private suspend fun TvController.reportedMacAddress(): String? = when (this) {
    is BraviaController -> fetchMacAddress()
    is SamsungController -> fetchMacAddress()
    is LgWebOsController -> fetchMacAddress()
    is RokuController -> fetchMacAddress()
    is SkyQController -> fetchMacAddress()
    else -> null
}
