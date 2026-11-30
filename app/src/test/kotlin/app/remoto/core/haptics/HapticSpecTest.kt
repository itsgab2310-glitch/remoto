package app.remoto.core.haptics

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class HapticSpecTest {

    @Test
    fun `intensity zero turns every pattern off`() {
        HapticPattern.entries.forEach { pattern ->
            assertThat(hapticSpec(pattern, 0, hasAmplitudeControl = true, sdkInt = 34)).isEqualTo(HapticSpec.None)
            assertThat(hapticSpec(pattern, 0, hasAmplitudeControl = false, sdkInt = 26)).isEqualTo(HapticSpec.None)
        }
    }

    @Test
    fun `amplitude scales with intensity and stays in range`() {
        val full = hapticSpec(HapticPattern.TAP, 100, true, 34) as HapticSpec.OneShot
        val half = hapticSpec(HapticPattern.TAP, 50, true, 34) as HapticSpec.OneShot
        val tiny = hapticSpec(HapticPattern.TAP, 1, true, 34) as HapticSpec.OneShot
        assertThat(full.amplitude).isEqualTo(170)
        assertThat(half.amplitude).isEqualTo(85)
        assertThat(tiny.amplitude).isAtLeast(1)
        val over = hapticSpec(HapticPattern.HEAVY, 250, true, 34) as HapticSpec.Waveform
        assertThat(over.amplitudes.max()).isEqualTo(255)
    }

    @Test
    fun `patterns are distinct`() {
        val specs = HapticPattern.entries.map { hapticSpec(it, 60, true, 34) }
        assertThat(specs.toSet()).hasSize(HapticPattern.entries.size)
        assertThat(hapticSpec(HapticPattern.HEAVY, 60, true, 34)).isInstanceOf(HapticSpec.Waveform::class.java)
    }

    @Test
    fun `without amplitude control API 29+ uses predefined effects`() {
        assertThat(hapticSpec(HapticPattern.TAP, 60, false, 29)).isEqualTo(HapticSpec.Predefined(PredefinedEffect.CLICK))
        assertThat(hapticSpec(HapticPattern.CONFIRM, 60, false, 29)).isEqualTo(HapticSpec.Predefined(PredefinedEffect.HEAVY_CLICK))
        assertThat(hapticSpec(HapticPattern.HEAVY, 60, false, 29)).isEqualTo(HapticSpec.Predefined(PredefinedEffect.DOUBLE_CLICK))
        assertThat(hapticSpec(HapticPattern.TICK, 60, false, 29)).isEqualTo(HapticSpec.Predefined(PredefinedEffect.TICK))
    }

    @Test
    fun `old devices without amplitude control scale the duration`() {
        val strong = hapticSpec(HapticPattern.TAP, 100, false, 26) as HapticSpec.OneShot
        val weak = hapticSpec(HapticPattern.TAP, 10, false, 26) as HapticSpec.OneShot
        assertThat(strong.amplitude).isEqualTo(HapticSpec.DEFAULT_AMPLITUDE)
        assertThat(strong.durationMs).isEqualTo(15)
        assertThat(weak.durationMs).isLessThan(strong.durationMs)
        assertThat(weak.durationMs).isAtLeast(4)
    }
}
