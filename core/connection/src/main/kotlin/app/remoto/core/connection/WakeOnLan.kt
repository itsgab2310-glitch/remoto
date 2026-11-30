package app.remoto.core.connection

import app.remoto.core.model.TvError
import app.remoto.core.model.TvException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import javax.inject.Inject

/** Sends one UDP datagram. Abstracted so tests can capture packets instead of using the network. */
fun interface UdpSender {
    @Throws(IOException::class)
    fun send(payload: ByteArray, address: String, port: Int)
}

/** [UdpSender] backed by a broadcast-enabled [DatagramSocket]. */
class DatagramUdpSender : UdpSender {
    override fun send(payload: ByteArray, address: String, port: Int) {
        DatagramSocket().use { socket ->
            socket.broadcast = true
            socket.send(DatagramPacket(payload, payload.size, InetAddress.getByName(address), port))
        }
    }
}

/**
 * Wake-on-LAN: broadcasts the magic packet (6 × `0xFF` followed by 16 × MAC) on UDP ports 9 and 7 to
 * `255.255.255.255`, to the subnet broadcast of the TV's address and to each local interface's broadcast.
 */
class WakeOnLan(
    private val sender: UdpSender,
    private val localBroadcasts: () -> List<String>,
    private val ioDispatcher: CoroutineDispatcher,
) {
    @Inject
    constructor() : this(DatagramUdpSender(), ::interfaceBroadcastAddresses, Dispatchers.IO)

    /**
     * Sends the magic packet for [mac]. [host] (the TV's last known IPv4) adds its /24 broadcast as a target.
     *
     * @throws IllegalArgumentException if [mac] is not a valid MAC address.
     * @throws TvException with [TvError.Unreachable] if no packet could be sent at all.
     */
    suspend fun wake(mac: String, host: String? = null) {
        val packet = magicPacket(parseMac(mac))
        val targets = buildList {
            add(LIMITED_BROADCAST)
            host?.let(::subnetBroadcast)?.let(::add)
            addAll(localBroadcasts())
        }.distinct()
        withContext(ioDispatcher) {
            var lastError: IOException? = null
            var sent = 0
            for (address in targets) {
                for (port in PORTS) {
                    try {
                        sender.send(packet, address, port)
                        sent++
                    } catch (e: IOException) {
                        lastError = e
                    }
                }
            }
            if (sent == 0) throw TvException(TvError.Unreachable, "Wake-on-LAN failed", lastError)
        }
    }

    companion object {
        /** Destination UDP ports, in send order. */
        val PORTS = listOf(9, 7)
        const val LIMITED_BROADCAST = "255.255.255.255"
        private const val MAC_BYTES = 6
        private val SEPARATORS = Regex("[:\\-.\\s]")
        private val HEX12 = Regex("[0-9a-fA-F]{12}")

        /** Parses `AA:BB:CC:DD:EE:FF`, `aa-bb-cc-dd-ee-ff`, `aabb.ccdd.eeff` or `AABBCCDDEEFF`. */
        fun parseMac(mac: String): ByteArray {
            val hex = mac.trim().replace(SEPARATORS, "")
            require(HEX12.matches(hex)) { "Invalid MAC address: $mac" }
            return ByteArray(MAC_BYTES) { i -> hex.substring(i * 2, i * 2 + 2).toInt(16).toByte() }
        }

        /** Canonical `AA:BB:CC:DD:EE:FF` form, or `null` when [mac] is not valid. */
        fun normalizeMac(mac: String): String? =
            runCatching { parseMac(mac) }.getOrNull()
                ?.joinToString(":") { "%02X".format(it.toInt() and 0xFF) }

        fun isValidMac(mac: String): Boolean = normalizeMac(mac) != null

        /** 102-byte magic packet for a 6-byte [mac]. */
        fun magicPacket(mac: ByteArray): ByteArray {
            require(mac.size == MAC_BYTES) { "MAC must be 6 bytes" }
            return ByteArray(6) { 0xFF.toByte() } + ByteArray(16 * MAC_BYTES) { mac[it % MAC_BYTES] }
        }

        /** `/24` broadcast of an IPv4 literal (`192.168.1.37` → `192.168.1.255`), `null` for anything else. */
        fun subnetBroadcast(host: String): String? {
            val parts = host.trim().split('.')
            if (parts.size != 4 || parts.any { p -> p.toIntOrNull()?.let { it in 0..255 } != true }) return null
            return parts.take(3).joinToString(".") + ".255"
        }
    }
}

/** Broadcast addresses of all up, non-loopback IPv4 interfaces (uses the real prefix length). */
private fun interfaceBroadcastAddresses(): List<String> = runCatching {
    NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
        .filter { it.isUp && !it.isLoopback }
        .flatMap { it.interfaceAddresses }
        .filter { it.address is Inet4Address }
        .mapNotNull { it.broadcast?.hostAddress }
}.getOrDefault(emptyList())
