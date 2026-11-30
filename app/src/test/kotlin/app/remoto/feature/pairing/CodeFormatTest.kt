package app.remoto.feature.pairing

import app.remoto.core.model.PairingMethod
import app.remoto.core.model.TvProtocol
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class CodeFormatTest {

    @Test
    fun `format follows method and protocol`() {
        assertThat(CodeFormat.of(PairingMethod.CODE_ON_TV, TvProtocol.ANDROID_TV_REMOTE_V2)).isEqualTo(CodeFormat.HEX_6)
        assertThat(CodeFormat.of(PairingMethod.CODE_ON_TV, TvProtocol.SONY_BRAVIA)).isEqualTo(CodeFormat.DIGITS_4)
        assertThat(CodeFormat.of(PairingMethod.PRE_SHARED_KEY, TvProtocol.SONY_BRAVIA)).isEqualTo(CodeFormat.PRE_SHARED_KEY)
        assertThat(CodeFormat.of(PairingMethod.NONE, TvProtocol.SONY_BRAVIA)).isNull()
    }

    @Test
    fun `sanitize and completeness`() {
        assertThat(CodeFormat.HEX_6.sanitize("ab 12-cg9fz7")).isEqualTo("AB12C9")
        assertThat(CodeFormat.HEX_6.isComplete("AB12C")).isFalse()
        assertThat(CodeFormat.HEX_6.isComplete("AB12C9")).isTrue()
        assertThat(CodeFormat.DIGITS_4.sanitize("12a345")).isEqualTo("1234")
        assertThat(CodeFormat.PRE_SHARED_KEY.sanitize(" my key ")).isEqualTo("mykey")
        assertThat(CodeFormat.PRE_SHARED_KEY.isComplete("")).isFalse()
    }
}
