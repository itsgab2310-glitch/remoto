package app.remoto.ui.components

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class PillFitTest {
    private fun fit(available: Int?, text: Int, hasIcon: Boolean = true) =
        pillFit(available, text, iconPx = 20, gapPx = 8, roomyPaddingPx = 16, tightPaddingPx = 8, hasIcon = hasIcon)

    @Test
    fun `roomy when everything fits`() {
        assertThat(fit(100, 40)).isEqualTo(PillFit.ROOMY) // 40 + 28 + 32 = 100
        assertThat(fit(null, 500)).isEqualTo(PillFit.ROOMY)
    }

    @Test
    fun `tightens the padding before dropping the label`() {
        assertThat(fit(99, 40)).isEqualTo(PillFit.TIGHT)
        assertThat(fit(84, 40)).isEqualTo(PillFit.TIGHT) // 40 + 28 + 16
    }

    @Test
    fun `too narrow shows the icon only, never a wrapped label`() {
        assertThat(fit(83, 40)).isEqualTo(PillFit.ICON_ONLY)
    }

    @Test
    fun `without an icon the label is ellipsized on one line`() {
        assertThat(fit(56, 40, hasIcon = false)).isEqualTo(PillFit.TIGHT)
        assertThat(fit(40, 40, hasIcon = false)).isEqualTo(PillFit.ELLIPSIS)
    }
}
