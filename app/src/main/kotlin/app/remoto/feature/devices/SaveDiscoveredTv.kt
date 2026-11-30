package app.remoto.feature.devices

import app.remoto.core.data.TvRepository
import app.remoto.core.model.DiscoveredTv
import app.remoto.core.model.TvDevice
import kotlinx.coroutines.flow.first
import java.util.UUID
import javax.inject.Inject

/** Turns a discovered / probed TV into a saved [TvDevice]. */
class SaveDiscoveredTv @Inject constructor(private val tvRepository: TvRepository) {
    /**
     * Saves [tv] under a new UUID and returns its id. If a TV with the same host is already saved, nothing is
     * written and the existing id is returned (no duplicates when the user taps twice or re-adds by IP).
     */
    suspend operator fun invoke(tv: DiscoveredTv): String {
        tvRepository.devices.first().firstOrNull { it.host == tv.host }?.let { return it.id }
        val device = TvDevice(
            id = UUID.randomUUID().toString(),
            name = tv.name,
            host = tv.host,
            protocol = tv.protocol,
            brand = tv.brand,
            port = tv.port,
            macAddress = tv.macAddress,
            model = tv.model,
            secondaryProtocols = tv.secondaryProtocols,
        )
        tvRepository.upsert(device)
        return device.id
    }
}
