package app.remoto.core.ui

import app.remoto.core.input.contentDescriptionRes
import app.remoto.core.model.RemoteKey
import app.remoto.core.model.TvCapability
import app.remoto.core.model.TvError
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class UiErrorTest {

    @Test
    fun `tv errors map to ui errors`() {
        assertThat(TvError.Unreachable.toUiError()).isEqualTo(UiError.TV_UNREACHABLE)
        assertThat(TvError.Timeout.toUiError()).isEqualTo(UiError.TIMEOUT)
        assertThat(TvError.PairingRequired.toUiError()).isEqualTo(UiError.PAIRING_REQUIRED)
        assertThat(TvError.PairingRejected.toUiError()).isEqualTo(UiError.PAIRING_REJECTED)
        assertThat(TvError.Unsupported(TvCapability.VOLUME_SET).toUiError()).isEqualTo(UiError.UNSUPPORTED)
        assertThat(TvError.Protocol("x").toUiError()).isEqualTo(UiError.PROTOCOL)
        assertThat(TvError.Protocol("adb_disabled").toUiError()).isEqualTo(UiError.ADB_DISABLED)
    }

    @Test
    fun `every error and every key has its own string`() {
        assertThat(UiError.entries.map { it.messageRes }.toSet()).hasSize(UiError.entries.size)
        assertThat(RemoteKey.entries.map { it.contentDescriptionRes }.toSet()).hasSize(RemoteKey.entries.size)
    }
}
