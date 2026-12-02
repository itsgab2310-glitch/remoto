package app.remoto.protocol.firetv

import app.remoto.core.model.RemoteKey
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class FireTvKeyCodesTest {
    @Test
    fun `every key maps to a distinct Android key code`() {
        val codes = RemoteKey.entries.map { it.fireTvKeyCode }
        assertThat(codes).containsNoDuplicates()
        assertThat(codes.all { it in 1..288 }).isTrue()
    }

    @Test
    fun `well-known key codes`() {
        val expected = mapOf(
            RemoteKey.POWER to 26, RemoteKey.POWER_ON to 224, RemoteKey.POWER_OFF to 223,
            RemoteKey.UP to 19, RemoteKey.DOWN to 20, RemoteKey.LEFT to 21, RemoteKey.RIGHT to 22, RemoteKey.OK to 23,
            RemoteKey.BACK to 4, RemoteKey.HOME to 3, RemoteKey.MENU to 82,
            RemoteKey.PLAY to 126, RemoteKey.PAUSE to 127, RemoteKey.PLAY_PAUSE to 85, RemoteKey.STOP to 86,
            RemoteKey.FAST_FORWARD to 90, RemoteKey.REWIND to 89, RemoteKey.NEXT to 87, RemoteKey.PREVIOUS to 88,
            RemoteKey.VOLUME_UP to 24, RemoteKey.VOLUME_DOWN to 25, RemoteKey.MUTE to 164,
            RemoteKey.CHANNEL_UP to 166, RemoteKey.CHANNEL_DOWN to 167,
            RemoteKey.INPUT to 178, RemoteKey.INFO to 165, RemoteKey.GUIDE to 172, RemoteKey.SETTINGS to 176,
            RemoteKey.SEARCH to 84, RemoteKey.ASSISTANT to 219, RemoteKey.CAPTIONS to 175,
            RemoteKey.RED to 183, RemoteKey.GREEN to 184, RemoteKey.YELLOW to 185, RemoteKey.BLUE to 186,
            RemoteKey.DEL to 67, RemoteKey.ENTER to 66,
        )
        expected.forEach { (key, code) -> assertThat(key.fireTvKeyCode).isEqualTo(code) }
    }

    @Test
    fun `digits map to KEYCODE_0 to KEYCODE_9`() {
        val digits = listOf(
            RemoteKey.DIGIT_0, RemoteKey.DIGIT_1, RemoteKey.DIGIT_2, RemoteKey.DIGIT_3, RemoteKey.DIGIT_4,
            RemoteKey.DIGIT_5, RemoteKey.DIGIT_6, RemoteKey.DIGIT_7, RemoteKey.DIGIT_8, RemoteKey.DIGIT_9,
        )
        assertThat(digits.map { it.fireTvKeyCode }).isEqualTo((7..16).toList())
    }
}
