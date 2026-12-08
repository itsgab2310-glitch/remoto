package app.remoto.feature.pairing

import app.remoto.R
import app.remoto.core.model.PairingMethod
import app.remoto.core.model.TvBrand
import app.remoto.core.model.TvDevice
import app.remoto.core.model.TvProtocol
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class PairingCopyTest {
    private fun tv(protocol: TvProtocol) = TvDevice("tv", "TV", "192.168.1.40", protocol, TvBrand.OTHER)

    @Test
    fun `expected method follows the protocol`() {
        assertThat(expectedPairingMethod(TvProtocol.ANDROID_TV_REMOTE_V2)).isEqualTo(PairingMethod.CODE_ON_TV)
        assertThat(expectedPairingMethod(TvProtocol.SONY_BRAVIA)).isEqualTo(PairingMethod.CODE_ON_TV)
        assertThat(expectedPairingMethod(TvProtocol.FIRE_TV)).isEqualTo(PairingMethod.ACCEPT_ON_TV)
        assertThat(expectedPairingMethod(TvProtocol.SAMSUNG_TIZEN)).isEqualTo(PairingMethod.ACCEPT_ON_TV)
        assertThat(expectedPairingMethod(TvProtocol.LG_WEBOS)).isEqualTo(PairingMethod.ACCEPT_ON_TV)
        assertThat(expectedPairingMethod(TvProtocol.ROKU_ECP)).isEqualTo(PairingMethod.NONE)
        assertThat(expectedPairingMethod(TvProtocol.SKY_Q)).isEqualTo(PairingMethod.NONE)
    }

    @Test
    fun `accept-on-TV and no-pairing TVs never ask for a code`() {
        listOf(TvProtocol.FIRE_TV, TvProtocol.SAMSUNG_TIZEN, TvProtocol.LG_WEBOS, TvProtocol.ROKU_ECP, TvProtocol.SKY_Q).forEach { protocol ->
            listOf(PairingStep.CONNECTING, PairingStep.REQUESTING_CODE).forEach { step ->
                assertThat(PairingUiState(tv(protocol), step).instructionsRes).isEqualTo(R.string.pairing_connecting_to_tv)
            }
        }
    }

    @Test
    fun `code TVs ask for a code only while requesting it`() {
        val androidTv = tv(TvProtocol.ANDROID_TV_REMOTE_V2)
        assertThat(PairingUiState(androidTv, PairingStep.CONNECTING).instructionsRes).isEqualTo(R.string.pairing_connecting)
        assertThat(PairingUiState(androidTv, PairingStep.REQUESTING_CODE).instructionsRes).isEqualTo(R.string.pairing_requesting_code)
    }

    @Test
    fun `the method told by the TV wins over the protocol guess`() {
        val state = PairingUiState(tv(TvProtocol.SONY_BRAVIA), PairingStep.REQUESTING_CODE, method = PairingMethod.NONE)
        assertThat(state.instructionsRes).isEqualTo(R.string.pairing_connecting_to_tv)
        assertThat(PairingUiState(null, PairingStep.REQUESTING_CODE).instructionsRes).isEqualTo(R.string.pairing_requesting_code)
    }
}
