package app.remoto.core.input

import android.view.KeyEvent
import app.remoto.core.model.RemoteKey
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class VolumeKeyRouterTest {

    private class Target(var accepts: Boolean = true) : VolumeKeyTarget {
        val received = mutableListOf<RemoteKey>()
        override val acceptsVolumeKeys get() = accepts
        override fun onVolumeKey(key: RemoteKey) {
            received += key
        }
    }

    private val router = VolumeKeyRouter()
    private val up = KeyEvent.KEYCODE_VOLUME_UP
    private val down = KeyEvent.KEYCODE_VOLUME_DOWN

    private fun press(code: Int, repeat: Int = 0, at: Long = 0) = router.onKeyEvent(code, KeyEvent.ACTION_DOWN, repeat, at)
    private fun release(code: Int, at: Long = 0) = router.onKeyEvent(code, KeyEvent.ACTION_UP, 0, at)

    @Test
    fun `without a target the system handles volume keys`() {
        assertThat(press(up)).isFalse()
        assertThat(release(up)).isFalse()
    }

    @Test
    fun `an accepting target consumes press and release`() {
        val target = Target().also(router::register)
        assertThat(press(up)).isTrue()
        assertThat(release(up)).isTrue()
        assertThat(press(down)).isTrue()
        assertThat(target.received).containsExactly(RemoteKey.VOLUME_UP, RemoteKey.VOLUME_DOWN).inOrder()
    }

    @Test
    fun `a target that does not accept lets the system handle the key`() {
        val target = Target(accepts = false).also(router::register)
        assertThat(press(up)).isFalse()
        assertThat(release(up)).isFalse()
        assertThat(target.received).isEmpty()
    }

    @Test
    fun `other keys are never consumed`() {
        Target().also(router::register)
        assertThat(router.onKeyEvent(KeyEvent.KEYCODE_BACK, KeyEvent.ACTION_DOWN, 0, 0)).isFalse()
        assertThat(router.onKeyEvent(KeyEvent.KEYCODE_VOLUME_MUTE, KeyEvent.ACTION_DOWN, 0, 0)).isFalse()
    }

    @Test
    fun `unregister only removes the registered target`() {
        val old = Target()
        val current = Target()
        router.register(old)
        router.register(current)
        router.unregister(old)
        assertThat(press(up)).isTrue()
        router.unregister(current)
        assertThat(press(up)).isFalse()
        assertThat(current.received).hasSize(1)
    }

    @Test
    fun `OS auto-repeat is throttled to the volume cadence`() {
        val target = Target().also(router::register)
        press(up, at = 0)
        // OS repeats every 50 ms: the first forwarded repeat waits the 400 ms initial delay, then one per 220 ms.
        var t = 50L
        var repeat = 1
        while (t <= 1_100) {
            assertThat(press(up, repeat++, t)).isTrue() // dropped repeats are still consumed
            t += 50
        }
        // Sent at 0, 400, 650 (>= 620), 900 (>= 870)
        assertThat(target.received).hasSize(4)
    }

    @Test
    fun `one hold sends at most 20 steps`() {
        val target = Target().also(router::register)
        press(up, at = 0)
        for (i in 1..400) press(up, i, i * 50L)
        assertThat(target.received).hasSize(RepeatProfile.VOLUME.maxSteps)
        release(up, 20_050)
        press(up, at = 20_100)
        assertThat(target.received).hasSize(RepeatProfile.VOLUME.maxSteps + 1)
    }

    @Test
    fun `repeats keep being swallowed if the target stops accepting mid-hold`() {
        val target = Target().also(router::register)
        press(up, at = 0)
        target.accepts = false
        assertThat(press(up, 1, 500)).isTrue()
        assertThat(release(up, 600)).isTrue()
        assertThat(target.received).hasSize(1)
    }
}
