package app.remoto.core.data

import app.remoto.core.data.db.Converters
import app.remoto.core.model.TvProtocol
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class ConvertersTest {
    private val converters = Converters()

    @Test
    fun `round-trips protocol lists`() {
        val list = listOf(TvProtocol.SONY_BRAVIA, TvProtocol.ANDROID_TV_REMOTE_V2)
        assertThat(converters.stringToProtocols(converters.protocolsToString(list))).isEqualTo(list)
        assertThat(converters.stringToProtocols(converters.protocolsToString(emptyList()))).isEmpty()
    }

    @Test
    fun `unknown protocol names are dropped`() {
        assertThat(converters.stringToProtocols("SONY_BRAVIA,FUTURE_PROTOCOL")).containsExactly(TvProtocol.SONY_BRAVIA)
    }
}
