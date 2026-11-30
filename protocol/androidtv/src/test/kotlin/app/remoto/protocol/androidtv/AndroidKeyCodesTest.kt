package app.remoto.protocol.androidtv

import app.remoto.core.model.KeyAction
import app.remoto.core.model.RemoteKey
import app.remoto.protocol.androidtv.proto.remote.RemoteDirection
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class AndroidKeyCodesTest {
    @Test
    fun `every key maps to a distinct Android key code`() {
        val codes = RemoteKey.entries.map { it.androidKeyCode }
        assertThat(codes).containsNoDuplicates()
        assertThat(codes.all { it > 0 }).isTrue()
    }

    @Test
    fun `well-known key codes`() {
        assertThat(RemoteKey.POWER.androidKeyCode).isEqualTo(26)
        assertThat(RemoteKey.POWER_ON.androidKeyCode).isEqualTo(224)
        assertThat(RemoteKey.POWER_OFF.androidKeyCode).isEqualTo(223)
        assertThat(RemoteKey.OK.androidKeyCode).isEqualTo(23)
        assertThat(RemoteKey.MUTE.androidKeyCode).isEqualTo(164)
        assertThat(RemoteKey.INPUT.androidKeyCode).isEqualTo(178)
        assertThat(RemoteKey.ASSISTANT.androidKeyCode).isEqualTo(219)
        assertThat(RemoteKey.DIGIT_0.androidKeyCode).isEqualTo(7)
        assertThat(RemoteKey.DIGIT_9.androidKeyCode).isEqualTo(16)
        assertThat(RemoteKey.BLUE.androidKeyCode).isEqualTo(186)
    }

    @Test
    fun `key actions map to directions`() {
        assertThat(KeyAction.PRESS.direction).isEqualTo(RemoteDirection.SHORT)
        assertThat(KeyAction.DOWN.direction).isEqualTo(RemoteDirection.START_LONG)
        assertThat(KeyAction.UP.direction).isEqualTo(RemoteDirection.END_LONG)
    }
}
