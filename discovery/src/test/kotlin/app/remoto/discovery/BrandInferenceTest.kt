package app.remoto.discovery

import app.remoto.core.model.TvBrand
import app.remoto.core.model.TvProtocol
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class BrandInferenceTest {

    @Test
    fun `recognizes manufacturers, product lines and models`() {
        mapOf(
            "Sony Corporation" to TvBrand.SONY,
            "BRAVIA 4K VH2" to TvBrand.SONY,
            "KD-55XH9096 BRAVIA" to TvBrand.SONY,
            "Samsung Electronics" to TvBrand.SAMSUNG,
            "LG Electronics" to TvBrand.LG,
            "[LG] webOS TV OLED55C3" to TvBrand.LG,
            "Philips" to TvBrand.PHILIPS,
            "TCL Roku TV" to TvBrand.TCL,
            "Hisense VIDAA" to TvBrand.HISENSE,
            "Xiaomi Mi Box S" to TvBrand.XIAOMI,
            "Fire TV Stick 4K" to TvBrand.AMAZON,
            "AFTMM" to TvBrand.AMAZON,
            "Roku Ultra" to TvBrand.ROKU,
            "Chromecast with Google TV" to TvBrand.GOOGLE,
            "Sky" to TvBrand.SKY,
            "Sky Q" to TvBrand.SKY,
            "SKYQ Mini" to TvBrand.SKY,
            "Sky Italia" to TvBrand.SKY,
        ).forEach { (hint, brand) -> assertThat(BrandInference.fromText(listOf(hint))).isEqualTo(brand) }
    }

    @Test
    fun `does not match lg inside other words`() {
        assertThat(BrandInference.fromText(listOf("Elgato bulb", "Algorithm"))).isNull()
    }

    @Test
    fun `does not match sky inside other words`() {
        assertThat(BrandInference.fromText(listOf("Skyworth TV", "Blue skyline"))).isNull()
    }

    @Test
    fun `earlier hints win`() {
        assertThat(BrandInference.fromText(listOf(null, " ", "Sony", "Google"))).isEqualTo(TvBrand.SONY)
    }

    @Test
    fun `falls back to the protocol then OTHER`() {
        assertThat(BrandInference.infer(listOf("Living room"), listOf(TvProtocol.ANDROID_TV_REMOTE_V2, TvProtocol.SONY_BRAVIA)))
            .isEqualTo(TvBrand.SONY)
        assertThat(BrandInference.infer(listOf("Living room"), listOf(TvProtocol.ROKU_ECP))).isEqualTo(TvBrand.ROKU)
        assertThat(BrandInference.infer(listOf("Salotto"), listOf(TvProtocol.SKY_Q))).isEqualTo(TvBrand.SKY)
        assertThat(BrandInference.infer(listOf("Living room"), listOf(TvProtocol.ANDROID_TV_REMOTE_V2))).isEqualTo(TvBrand.OTHER)
    }
}
