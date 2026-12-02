package app.remoto.feature.remote

import app.remoto.core.model.RemoteKey
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class TwoFingerVolumeTest {

    @Test
    fun `spread raises, pinch lowers`() {
        val g = TwoFingerVolume(scrollStepPx = 50f, pinchStepPx = 100f, throttleMs = 220)
        assertThat(g.onMove(spanDelta = 60f, dy = 2f, time = 0)).isNull()
        assertThat(g.onMove(spanDelta = 60f, dy = 0f, time = 10)).isEqualTo(RemoteKey.VOLUME_UP)
        assertThat(g.onMove(spanDelta = -120f, dy = 0f, time = 100)).isNull() // throttled
        assertThat(g.onMove(spanDelta = -1f, dy = 0f, time = 300)).isEqualTo(RemoteKey.VOLUME_DOWN)
    }

    @Test
    fun `vertical two-finger scroll still works`() {
        val g = TwoFingerVolume(scrollStepPx = 50f, pinchStepPx = 100f, throttleMs = 220)
        assertThat(g.onMove(spanDelta = 1f, dy = -60f, time = 0)).isEqualTo(RemoteKey.VOLUME_UP)
        assertThat(g.onMove(spanDelta = 0f, dy = 60f, time = 500)).isEqualTo(RemoteKey.VOLUME_DOWN)
    }
}
