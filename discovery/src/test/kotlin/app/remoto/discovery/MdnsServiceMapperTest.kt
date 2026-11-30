package app.remoto.discovery

import app.remoto.core.model.DiscoverySource
import app.remoto.core.model.TvProtocol
import app.remoto.discovery.mdns.MdnsService
import app.remoto.discovery.mdns.MdnsServiceMapper
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class MdnsServiceMapperTest {

    @Test
    fun `android tv remote service`() {
        val record = MdnsServiceMapper.toRecord(
            MdnsService("_androidtvremote2._tcp", "BRAVIA\\0324K VH2", "192.168.1.40", 6466, mapOf("bt" to "11:22:33:44:55:66")),
        )
        assertThat(record).isEqualTo(
            DiscoveryRecord("192.168.1.40", TvProtocol.ANDROID_TV_REMOTE_V2, DiscoverySource.MDNS, 6466, "BRAVIA 4K VH2", namePriority = NamePriority.MDNS),
        )
    }

    @Test
    fun `cast service only enriches`() {
        val record = MdnsServiceMapper.toRecord(
            MdnsService("._googlecast._tcp.local.", "BRAVIA-abc123", "192.168.1.40", 8009, mapOf("fn" to "Salotto", "md" to "BRAVIA 4K VH2")),
        )!!
        assertThat(record.protocol).isNull()
        assertThat(record.name).isEqualTo("Salotto")
        assertThat(record.model).isEqualTo("BRAVIA 4K VH2")
        assertThat(record.namePriority).isEqualTo(NamePriority.CAST)
    }

    @Test
    fun `fire tv uses the TXT friendly name`() {
        val record = MdnsServiceMapper.toRecord(MdnsService("_amzn-wplay._tcp", "amzn.dmgr:ABC", "10.0.0.8", 40000, mapOf("n" to "Fire TV Stick")))!!
        assertThat(record.protocol).isEqualTo(TvProtocol.FIRE_TV)
        assertThat(record.name).isEqualTo("Fire TV Stick")
        assertThat(record.port).isNull()
    }

    @Test
    fun `unknown types are ignored`() {
        assertThat(MdnsServiceMapper.toRecord(MdnsService("_ipp._tcp", "printer", "10.0.0.9", 631, emptyMap()))).isNull()
    }
}
