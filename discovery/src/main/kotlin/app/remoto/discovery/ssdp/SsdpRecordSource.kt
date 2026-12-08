package app.remoto.discovery.ssdp

import app.remoto.core.model.DiscoverySource
import app.remoto.discovery.DiscoveryRecord
import app.remoto.discovery.NamePriority
import app.remoto.discovery.RecordSource
import app.remoto.discovery.net.LocalHttpClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.ProducerScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.SocketTimeoutException
import javax.inject.Inject

/**
 * SSDP discovery: multicasts `M-SEARCH` for every [SsdpTargets.SEARCH_TARGETS] entry every
 * [ROUND_INTERVAL_MS] while collected, and fetches each new `LOCATION` description once for names/models.
 */
class SsdpRecordSource @Inject constructor(private val http: LocalHttpClient) : RecordSource {

    override fun records(): Flow<DiscoveryRecord> = channelFlow {
        val described = mutableSetOf<String>()
        withContext(Dispatchers.IO) {
            DatagramSocket().use { socket ->
                socket.soTimeout = RECEIVE_TIMEOUT_MS
                val buffer = ByteArray(MAX_DATAGRAM)
                while (isActive) {
                    sendSearches(socket)
                    val roundEnd = System.currentTimeMillis() + ROUND_INTERVAL_MS
                    while (isActive && System.currentTimeMillis() < roundEnd) {
                        val packet = DatagramPacket(buffer, buffer.size)
                        try {
                            socket.receive(packet)
                        } catch (_: SocketTimeoutException) {
                            continue
                        }
                        val text = String(packet.data, packet.offset, packet.length, Charsets.UTF_8)
                        val response = SsdpResponseParser.parse(text, packet.address.hostAddress.orEmpty()) ?: continue
                        handle(response, described)
                    }
                }
            }
        }
    }

    private fun sendSearches(socket: DatagramSocket) {
        val group = InetAddress.getByName(SsdpTargets.MULTICAST_ADDRESS)
        repeat(SEND_REPEATS) {
            SsdpTargets.SEARCH_TARGETS.forEach { st ->
                val bytes = SsdpTargets.searchMessage(st).toByteArray(Charsets.US_ASCII)
                try {
                    socket.send(DatagramPacket(bytes, bytes.size, group, SsdpTargets.PORT))
                } catch (_: IOException) {
                    // No route (e.g. Wi-Fi just dropped): the next round will try again.
                }
            }
        }
    }

    private suspend fun ProducerScope<DiscoveryRecord>.handle(response: SsdpResponse, described: MutableSet<String>) {
        val protocol = SsdpTargets.protocolFor(response)
        if (protocol != null) send(DiscoveryRecord(response.host, protocol, DiscoverySource.SSDP, port = SsdpTargets.controlPortFor(protocol)))
        val location = response.location ?: return
        if (!SsdpTargets.worthDescribing(response) || described.size >= MAX_DESCRIBED || !described.add(location)) return
        launch {
            val result = http.get(location, DESCRIPTION_TIMEOUT_MS)?.takeIf { it.code == 200 } ?: return@launch
            val description = DeviceDescriptionParser.parse(result.body) ?: return@launch
            send(
                DiscoveryRecord(
                    host = response.host,
                    protocol = null,
                    source = DiscoverySource.SSDP,
                    name = description.friendlyName,
                    model = description.modelName,
                    manufacturer = description.manufacturer,
                    namePriority = NamePriority.UPNP,
                ),
            )
        }
    }

    private companion object {
        const val RECEIVE_TIMEOUT_MS = 500
        const val ROUND_INTERVAL_MS = 10_000L
        const val SEND_REPEATS = 2
        const val MAX_DATAGRAM = 4 * 1024
        const val DESCRIPTION_TIMEOUT_MS = 2_000
        /** Bounds the description fetches per scan (a hostile LAN device could advertise endless LOCATIONs). */
        const val MAX_DESCRIBED = 64
    }
}
