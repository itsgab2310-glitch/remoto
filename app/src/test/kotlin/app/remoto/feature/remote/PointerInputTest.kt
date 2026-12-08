package app.remoto.feature.remote

import app.remoto.core.model.TvCapability
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class PointerInputTest {
    @Test fun `gain grows with speed between the slow and fast thresholds`() {
        val a = PointerAccelerator(minGain = 1f, maxGain = 3f, slowSpeed = 0.5f, fastSpeed = 1.5f)
        assertThat(a.gain(0.1f)).isEqualTo(1f)
        assertThat(a.gain(1f)).isEqualTo(2f)
        assertThat(a.gain(10f)).isEqualTo(3f)
    }

    @Test fun `slow drags accumulate fractions until a whole pixel`() {
        val a = PointerAccelerator(minGain = 1f, maxGain = 1f, throttleMs = 0)
        assertThat(a.onMove(0.4f, 0f, time = 0)).isNull()
        assertThat(a.onMove(0.4f, 0f, time = 16)).isNull()
        assertThat(a.onMove(0.4f, -1.2f, time = 32)).isEqualTo(1 to -1)
        // 0.2 / -0.2 carried over
        assertThat(a.flush()).isNull()
    }

    @Test fun `moves within the throttle window add up and come out together`() {
        val a = PointerAccelerator(minGain = 2f, maxGain = 2f, throttleMs = 30)
        assertThat(a.onMove(1f, 0f, time = 100)).isEqualTo(2 to 0)
        assertThat(a.onMove(1f, 1f, time = 110)).isNull()
        assertThat(a.onMove(1f, 1f, time = 120)).isNull()
        assertThat(a.onMove(1f, 0f, time = 131)).isEqualTo(6 to 4)
        a.onMove(2f, 0f, time = 140)
        assertThat(a.flush()).isEqualTo(4 to 0)
    }

    @Test fun `fast flicks move further than slow drags of the same length`() {
        val slow = PointerAccelerator(throttleMs = 0)
        val fast = PointerAccelerator(throttleMs = 0)
        var slowX = 0
        var fastX = 0
        repeat(10) { i ->
            slow.onMove(1f, 0f, time = i * 16L)?.let { slowX += it.first }
            fast.onMove(30f, 0f, time = i * 16L)?.let { fastX += it.first }
        }
        assertThat(slowX).isAtLeast(10)
        assertThat(fastX / 30).isGreaterThan(slowX / 10)
    }

    @Test fun `two-finger scroll follows the content and is throttled`() {
        val s = ScrollAccumulator(gain = 2f, throttleMs = 100)
        assertThat(s.onMove(0f, -10f, time = 0)).isEqualTo(0 to 20) // fingers up = page down
        assertThat(s.onMove(0f, -10f, time = 50)).isNull()
        assertThat(s.onMove(0f, 5f, time = 120)).isEqualTo(0 to 10)
    }

    @Test fun `touchpad ui depends on the pointer capability`() {
        val withPointer = touchpadModeUi(setOf(TvCapability.KEYS, TvCapability.POINTER), TouchpadMode.POINTER)
        assertThat(withPointer).isEqualTo(TouchpadModeUi(showModeToggle = true, showPointerUnsupportedHint = false, mode = TouchpadMode.POINTER))
        val without = touchpadModeUi(setOf(TvCapability.KEYS), TouchpadMode.POINTER)
        assertThat(without).isEqualTo(TouchpadModeUi(showModeToggle = false, showPointerUnsupportedHint = true, mode = TouchpadMode.ARROWS))
        val offline = touchpadModeUi(emptySet(), TouchpadMode.ARROWS)
        assertThat(offline.showModeToggle || offline.showPointerUnsupportedHint).isFalse()
    }

    @Test fun `keypad buffer keeps the last four digits`() {
        var typed = ""
        listOf(1, 0, 5).forEach { typed = KeypadBuffer.append(typed, it) }
        assertThat(typed).isEqualTo("105")
        listOf(2, 3).forEach { typed = KeypadBuffer.append(typed, it) }
        assertThat(typed).isEqualTo("0523")
    }
}
