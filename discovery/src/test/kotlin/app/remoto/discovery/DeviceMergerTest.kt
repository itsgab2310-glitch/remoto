package app.remoto.discovery

import app.remoto.core.model.DiscoveredTv
import app.remoto.core.model.DiscoverySource
import app.remoto.core.model.TvBrand
import app.remoto.core.model.TvProtocol
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class DeviceMergerTest {

    private val sonyHost = "192.168.1.40"

    @Test
    fun `Sony Google TV becomes one candidate with Android TV primary and Bravia secondary`() {
        val merged = DeviceMerger.merge(
            listOf(
                DiscoveryRecord(sonyHost, TvProtocol.SONY_BRAVIA, DiscoverySource.SSDP),
                DiscoveryRecord(sonyHost, null, DiscoverySource.SSDP, name = "BRAVIA XR", model = "XR-55A80L", manufacturer = "Sony Corporation", namePriority = NamePriority.UPNP),
                DiscoveryRecord(sonyHost, TvProtocol.ANDROID_TV_REMOTE_V2, DiscoverySource.MDNS, port = 6466, name = "BRAVIA 4K VH2", namePriority = NamePriority.MDNS),
                DiscoveryRecord(sonyHost, null, DiscoverySource.MDNS, name = "Salotto", model = "BRAVIA 4K VH2", namePriority = NamePriority.CAST),
            ),
        )
        assertThat(merged).containsExactly(
            DiscoveredTv(
                name = "Salotto",
                host = sonyHost,
                protocol = TvProtocol.ANDROID_TV_REMOTE_V2,
                brand = TvBrand.SONY,
                port = 6466,
                model = "XR-55A80L",
                source = DiscoverySource.MDNS,
                secondaryProtocols = listOf(TvProtocol.SONY_BRAVIA),
            ),
        )
    }

    @Test
    fun `Sky Q over SSDP becomes a SKY candidate on the remote port`() {
        val merged = DeviceMerger.merge(
            listOf(
                DiscoveryRecord("192.168.1.60", TvProtocol.SKY_Q, DiscoverySource.SSDP, port = 49160),
                DiscoveryRecord("192.168.1.60", null, DiscoverySource.SSDP, name = "Sky Q", model = "ES240", manufacturer = "Sky", namePriority = NamePriority.UPNP),
            ),
        ).single()
        assertThat(merged.protocol).isEqualTo(TvProtocol.SKY_Q)
        assertThat(merged.brand).isEqualTo(TvBrand.SKY)
        assertThat(merged.port).isEqualTo(49160)
        assertThat(merged.name).isEqualTo("Sky Q")
    }

    @Test
    fun `duplicates collapse and hosts are normalized`() {
        val merged = DeviceMerger.merge(
            listOf(
                DiscoveryRecord("192.168.1.50", TvProtocol.ROKU_ECP, DiscoverySource.SSDP),
                DiscoveryRecord("192.168.1.50 ", TvProtocol.ROKU_ECP, DiscoverySource.SSDP),
                DiscoveryRecord("[FE80::1%wlan0]", TvProtocol.LG_WEBOS, DiscoverySource.SSDP),
                DiscoveryRecord("fe80::1", TvProtocol.LG_WEBOS, DiscoverySource.SSDP, name = "OLED"),
            ),
        )
        assertThat(merged.map { it.host to it.protocol }).containsExactly(
            "192.168.1.50" to TvProtocol.ROKU_ECP,
            "fe80::1" to TvProtocol.LG_WEBOS,
        ).inOrder()
        assertThat(merged.first { it.protocol == TvProtocol.ROKU_ECP }.secondaryProtocols).isEmpty()
    }

    @Test
    fun `metadata-only hosts are dropped`() {
        val merged = DeviceMerger.merge(listOf(DiscoveryRecord("192.168.1.9", null, DiscoverySource.MDNS, name = "Kitchen speaker")))
        assertThat(merged).isEmpty()
    }

    @Test
    fun `name falls back to model then host`() {
        val withModel = DeviceMerger.merge(listOf(DiscoveryRecord("10.0.0.2", TvProtocol.SAMSUNG_TIZEN, DiscoverySource.MANUAL, model = "QE55Q80")))
        assertThat(withModel.single().name).isEqualTo("QE55Q80")
        assertThat(withModel.single().brand).isEqualTo(TvBrand.SAMSUNG)
        val bare = DeviceMerger.merge(listOf(DiscoveryRecord("10.0.0.3", TvProtocol.ANDROID_TV_REMOTE_V2, DiscoverySource.MANUAL)))
        assertThat(bare.single().name).isEqualTo("10.0.0.3")
    }

    @Test
    fun `protocol preference puts Bravia ahead of others`() {
        val merged = DeviceMerger.merge(
            listOf(
                DiscoveryRecord("10.0.0.4", TvProtocol.ROKU_ECP, DiscoverySource.SSDP),
                DiscoveryRecord("10.0.0.4", TvProtocol.SONY_BRAVIA, DiscoverySource.SSDP),
            ),
        ).single()
        assertThat(merged.protocol).isEqualTo(TvProtocol.SONY_BRAVIA)
        assertThat(merged.secondaryProtocols).containsExactly(TvProtocol.ROKU_ECP)
    }

    @Test
    fun `results are sorted by name`() {
        val merged = DeviceMerger.merge(
            listOf(
                DiscoveryRecord("10.0.0.5", TvProtocol.ROKU_ECP, DiscoverySource.SSDP, name = "bedroom"),
                DiscoveryRecord("10.0.0.6", TvProtocol.ROKU_ECP, DiscoverySource.SSDP, name = "Attic"),
            ),
        )
        assertThat(merged.map { it.name }).containsExactly("Attic", "bedroom").inOrder()
    }
}
