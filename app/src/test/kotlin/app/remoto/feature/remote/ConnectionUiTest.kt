package app.remoto.feature.remote

import app.remoto.core.model.ConnectionState
import app.remoto.core.model.PairingMethod
import app.remoto.core.model.TvError
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class ConnectionUiTest {

    @Test
    fun mapping() {
        assertThat(connectionUi(ConnectionState.Connected, true, true)).isEqualTo(ConnectionUi.CONNECTED)
        assertThat(connectionUi(ConnectionState.Connecting, true, false)).isEqualTo(ConnectionUi.CONNECTING)
        assertThat(connectionUi(ConnectionState.Connecting, true, true)).isEqualTo(ConnectionUi.RECONNECTING)
        assertThat(connectionUi(ConnectionState.Failed(TvError.Timeout, willRetry = true), true, true)).isEqualTo(ConnectionUi.RECONNECTING)
        assertThat(connectionUi(ConnectionState.Failed(TvError.Timeout, willRetry = false), true, true)).isEqualTo(ConnectionUi.OFFLINE)
        assertThat(connectionUi(ConnectionState.Connecting, false, true)).isEqualTo(ConnectionUi.OFFLINE)
        assertThat(connectionUi(ConnectionState.Disconnected, true, false)).isEqualTo(ConnectionUi.OFFLINE)
        assertThat(connectionUi(ConnectionState.PairingRequired(PairingMethod.CODE_ON_TV), true, false))
            .isEqualTo(ConnectionUi.PAIRING_NEEDED)
    }
}
