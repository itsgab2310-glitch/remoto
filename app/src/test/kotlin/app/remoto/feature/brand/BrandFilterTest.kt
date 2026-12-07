package app.remoto.feature.brand

import app.remoto.core.model.DiscoveredTv
import app.remoto.core.model.DiscoverySource
import app.remoto.core.model.TvBrand
import app.remoto.core.model.TvProtocol
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class BrandFilterTest {

    private fun tv(host: String, protocol: TvProtocol, brand: TvBrand, secondary: List<TvProtocol> = emptyList()) =
        DiscoveredTv(host, host, protocol, brand, source = DiscoverySource.MDNS, secondaryProtocols = secondary)

    private val tcl = tv("tcl", TvProtocol.ANDROID_TV_REMOTE_V2, TvBrand.TCL)
    private val sony = tv("sony", TvProtocol.ANDROID_TV_REMOTE_V2, TvBrand.SONY, listOf(TvProtocol.SONY_BRAVIA))
    private val braviaOnly = tv("bravia", TvProtocol.SONY_BRAVIA, TvBrand.OTHER)
    private val fire = tv("fire", TvProtocol.FIRE_TV, TvBrand.AMAZON)
    private val all = listOf(tcl, sony, braviaOnly, fire)

    @Test
    fun `brands map to their protocols`() {
        assertThat(BrandChoice.SONY.protocols).containsExactly(TvProtocol.ANDROID_TV_REMOTE_V2, TvProtocol.SONY_BRAVIA)
        listOf(BrandChoice.GOOGLE, BrandChoice.PHILIPS, BrandChoice.TCL, BrandChoice.HISENSE, BrandChoice.XIAOMI).forEach {
            assertThat(it.protocols).containsExactly(TvProtocol.ANDROID_TV_REMOTE_V2)
            assertThat(it.setup).isEqualTo(SetupKind.GOOGLE_TV)
        }
        assertThat(BrandChoice.FIRE_TV.protocols).containsExactly(TvProtocol.FIRE_TV)
        assertThat(BrandChoice.FIRE_TV.setup).isEqualTo(SetupKind.FIRE_TV)
        assertThat(BrandChoice.SONY.setup).isEqualTo(SetupKind.SONY)
        assertThat(BrandChoice.OTHER.protocols).isEmpty()
    }

    @Test
    fun `every brand is available, none is coming soon`() {
        assertThat(BrandChoice.comingSoon).isEmpty()
        assertThat(BrandChoice.supported).containsExactly(
            BrandChoice.SONY, BrandChoice.SAMSUNG, BrandChoice.LG, BrandChoice.SKY, BrandChoice.GOOGLE, BrandChoice.FIRE_TV,
            BrandChoice.ROKU, BrandChoice.PHILIPS, BrandChoice.TCL, BrandChoice.HISENSE, BrandChoice.XIAOMI,
        ).inOrder()
        assertThat(BrandChoice.OTHER.available).isTrue()
    }

    @Test
    fun `sony keeps sony first, then other android tvs, bravia-only included`() {
        val result = BrandFilter.split(BrandChoice.SONY, all)
        assertThat(result.matching).containsExactly(sony, tcl, braviaOnly).inOrder()
        assertThat(result.others).containsExactly(fire)
    }

    @Test
    fun `android tv brand prefers its own brand and excludes fire tv and bravia-only`() {
        val result = BrandFilter.split(BrandChoice.TCL, all)
        assertThat(result.matching).containsExactly(tcl, sony).inOrder()
        assertThat(result.others).containsExactly(braviaOnly, fire).inOrder()
    }

    @Test
    fun `secondary protocols count as a match`() {
        val result = BrandFilter.split(BrandChoice.SONY, listOf(tv("x", TvProtocol.FIRE_TV, TvBrand.OTHER, listOf(TvProtocol.SONY_BRAVIA))))
        assertThat(result.matching).hasSize(1)
    }

    @Test
    fun `sky only matches Sky Q boxes and lists them first`() {
        assertThat(BrandChoice.SKY.protocols).containsExactly(TvProtocol.SKY_Q)
        assertThat(BrandChoice.SKY.setup).isEqualTo(SetupKind.SKY)
        val skyQ = tv("skyq", TvProtocol.SKY_Q, TvBrand.SKY)
        val unbranded = tv("box", TvProtocol.SKY_Q, TvBrand.OTHER)
        val result = BrandFilter.split(BrandChoice.SKY, listOf(tcl, unbranded, sony, skyQ))
        assertThat(result.matching).containsExactly(skyQ, unbranded).inOrder()
        assertThat(result.others).containsExactly(tcl, sony).inOrder()
        assertThat(BrandChoice.supported.indexOf(BrandChoice.SKY)).isEqualTo(BrandChoice.supported.indexOf(BrandChoice.LG) + 1)
    }

    @Test
    fun `fire tv only matches fire tv`() {
        val result = BrandFilter.split(BrandChoice.FIRE_TV, all)
        assertThat(result.matching).containsExactly(fire)
        assertThat(result.others).containsExactly(tcl, sony, braviaOnly).inOrder()
    }

    @Test
    fun `other matches everything in order`() {
        val result = BrandFilter.split(BrandChoice.OTHER, all)
        assertThat(result.matching).isEqualTo(all)
        assertThat(result.others).isEmpty()
    }

    @Test
    fun `unknown key falls back to other`() {
        assertThat(BrandChoice.fromKey("SONY")).isEqualTo(BrandChoice.SONY)
        assertThat(BrandChoice.fromKey("nope")).isEqualTo(BrandChoice.OTHER)
        assertThat(BrandChoice.fromKey(null)).isEqualTo(BrandChoice.OTHER)
    }
}
