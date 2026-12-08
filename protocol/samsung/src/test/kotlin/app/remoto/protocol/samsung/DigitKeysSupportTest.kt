package app.remoto.protocol.samsung

import app.remoto.core.model.DigitKeys
import app.remoto.core.model.TvProtocol
import app.remoto.core.model.supportsDigitKeys
import com.google.common.truth.Truth.assertThat
import org.junit.Test

/** Keeps [supportsDigitKeys] honest: the adapter really maps every digit key. */
class DigitKeysSupportTest {
    @Test fun everyDigitIsMapped() {
        DigitKeys.forEachIndexed { i, key ->
            assertThat(SamsungKeyCodes.codes[key]).isEqualTo("KEY_$i")
        }
        assertThat(TvProtocol.SAMSUNG_TIZEN.supportsDigitKeys()).isTrue()
    }
}
