package app.remoto.core.connection

import app.remoto.core.model.TvError
import app.remoto.core.model.TvException
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.IOException

class WakeOnLanTest {

    private data class Sent(val payload: ByteArray, val address: String, val port: Int)

    @Test
    fun `parses common MAC notations`() {
        val expected = byteArrayOf(0xAA.toByte(), 0xBB.toByte(), 0xCC.toByte(), 0x01, 0x02, 0x03)
        listOf("AA:BB:CC:01:02:03", "aa-bb-cc-01-02-03", "aabb.cc01.0203", "AABBCC010203", " aa:bb:cc:01:02:03 ")
            .forEach { assertThat(WakeOnLan.parseMac(it)).isEqualTo(expected) }
    }

    @Test
    fun `rejects invalid MACs`() {
        listOf("", "AA:BB:CC:01:02", "AA:BB:CC:01:02:03:04", "GG:BB:CC:01:02:03", "not a mac").forEach {
            assertThat(WakeOnLan.isValidMac(it)).isFalse()
            assertThrows(IllegalArgumentException::class.java) { WakeOnLan.parseMac(it) }
        }
    }

    @Test
    fun `normalizes to upper-case colon form`() {
        assertThat(WakeOnLan.normalizeMac("a1b2c3d4e5f6")).isEqualTo("A1:B2:C3:D4:E5:F6")
        assertThat(WakeOnLan.normalizeMac("zz")).isNull()
    }

    @Test
    fun `magic packet is six FF bytes then sixteen MAC repetitions`() {
        val mac = WakeOnLan.parseMac("01:23:45:67:89:AB")
        val packet = WakeOnLan.magicPacket(mac)
        assertThat(packet.size).isEqualTo(102)
        assertThat(packet.copyOfRange(0, 6).all { it == 0xFF.toByte() }).isTrue()
        (0 until 16).forEach { i -> assertThat(packet.copyOfRange(6 + i * 6, 12 + i * 6)).isEqualTo(mac) }
    }

    @Test
    fun `subnet broadcast of IPv4 hosts`() {
        assertThat(WakeOnLan.subnetBroadcast("192.168.1.37")).isEqualTo("192.168.1.255")
        assertThat(WakeOnLan.subnetBroadcast("10.0.0.300")).isNull()
        assertThat(WakeOnLan.subnetBroadcast("tv.local")).isNull()
    }

    @Test
    fun `sends to every broadcast target on ports 9 and 7`() = runTest {
        val sent = mutableListOf<Sent>()
        val wol = WakeOnLan(
            sender = { payload, address, port -> sent += Sent(payload, address, port) },
            localBroadcasts = { listOf("192.168.1.255", "10.0.0.255") },
            ioDispatcher = StandardTestDispatcher(testScheduler),
        )

        wol.wake("AA:BB:CC:DD:EE:FF", host = "192.168.1.40")

        assertThat(sent.map { it.address to it.port }).containsExactly(
            "255.255.255.255" to 9, "255.255.255.255" to 7,
            "192.168.1.255" to 9, "192.168.1.255" to 7,
            "10.0.0.255" to 9, "10.0.0.255" to 7,
        ).inOrder()
        assertThat(sent.first().payload).isEqualTo(WakeOnLan.magicPacket(WakeOnLan.parseMac("AA:BB:CC:DD:EE:FF")))
    }

    @Test
    fun `partial send failures are tolerated`() = runTest {
        var ok = 0
        val wol = WakeOnLan(
            sender = { _, address, _ -> if (address == "255.255.255.255") throw IOException("EACCES") else ok++ },
            localBroadcasts = { emptyList() },
            ioDispatcher = StandardTestDispatcher(testScheduler),
        )
        wol.wake("AA:BB:CC:DD:EE:FF", host = "192.168.1.40")
        assertThat(ok).isEqualTo(2)
    }

    @Test
    fun `total send failure is reported as unreachable`() = runTest {
        val wol = WakeOnLan(
            sender = { _, _, _ -> throw IOException("network down") },
            localBroadcasts = { emptyList() },
            ioDispatcher = StandardTestDispatcher(testScheduler),
        )
        val error = runCatching { wol.wake("AA:BB:CC:DD:EE:FF") }.exceptionOrNull()
        assertThat((error as TvException).error).isEqualTo(TvError.Unreachable)
    }
}
