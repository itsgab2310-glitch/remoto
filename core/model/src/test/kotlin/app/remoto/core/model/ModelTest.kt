package app.remoto.core.model

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class ModelTest {
    @Test fun knownAppLookupById() {
        assertThat(KnownApp.fromId("netflix")).isEqualTo(KnownApp.NETFLIX)
        assertThat(KnownApp.fromId("nope")).isNull()
    }

    @Test fun transientErrors() {
        assertThat(TvError.Unreachable.isTransient).isTrue()
        assertThat(TvError.PairingRequired.isTransient).isFalse()
    }
}
