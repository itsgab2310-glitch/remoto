package app.remoto.protocol.androidtv

import app.remoto.core.model.DigitKeys
import app.remoto.core.model.TvProtocol
import app.remoto.core.model.supportsDigitKeys
import com.google.common.truth.Truth.assertThat
import org.junit.Test

/** Keeps [supportsDigitKeys] honest: the adapter really maps every digit key. */
class DigitKeysSupportTest {
    @Test fun everyDigitIsMapped() {
        DigitKeys.forEachIndexed { i, key ->
            assertThat(key.androidKeyCode).isEqualTo(7 + i)
        }
        assertThat(TvProtocol.ANDROID_TV_REMOTE_V2.supportsDigitKeys()).isTrue()
    }
}
