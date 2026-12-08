package app.remoto.protocol.skyq

import app.remoto.core.model.DigitKeys
import app.remoto.core.model.TvProtocol
import app.remoto.core.model.supportsDigitKeys
import com.google.common.truth.Truth.assertThat
import org.junit.Test

/** Keeps [supportsDigitKeys] honest: the adapter really maps every digit key. */
class DigitKeysSupportTest {
    @Test fun everyDigitIsMapped() {
        DigitKeys.forEachIndexed { i, key ->
            assertThat(SkyQKeys.map[key]).isEqualTo(48 + i)
        }
        assertThat(TvProtocol.SKY_Q.supportsDigitKeys()).isTrue()
    }
}
