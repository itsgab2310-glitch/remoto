package app.remoto.protocol.bravia

import app.remoto.core.model.DigitKeys
import app.remoto.core.model.TvProtocol
import app.remoto.core.model.supportsDigitKeys
import com.google.common.truth.Truth.assertThat
import org.junit.Test

/** Keeps [supportsDigitKeys] honest: the adapter really maps every digit key. */
class DigitKeysSupportTest {
    @Test fun everyDigitIsMapped() {
        DigitKeys.forEachIndexed { i, key ->
            assertThat(IrccCodes.namesFor(key, pauseNext = false)).containsExactly("Num$i")
        }
        assertThat(TvProtocol.SONY_BRAVIA.supportsDigitKeys()).isTrue()
    }
}
