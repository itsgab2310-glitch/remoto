package app.remoto.ui

import android.app.Application
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import app.remoto.R
import app.remoto.feature.brand.BrandChoice
import app.remoto.feature.brand.BrandPickerScreen
import app.remoto.feature.brand.BrandSetupScreen
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w411dp-h891dp")
class BrandScreensTest {

    @get:Rule
    val rule = createComposeRule()

    @Test
    fun pickerShowsTilesAndReportsTheSelection() {
        val picked = mutableListOf<BrandChoice>()
        rule.setThemed { BrandPickerScreen(onBack = {}, onSelect = { picked += it }) }
        rule.onNodeWithText(str(R.string.brand_picker_title)).assertExists()
        rule.onNodeWithText(str(R.string.brand_tile_firetv)).assertExists()
        rule.onNodeWithText(str(R.string.brand_tcl)).performScrollTo().assertExists()
        rule.onNodeWithContentDescription(str(R.string.brand_sony), substring = true).performClick()
        rule.onNodeWithContentDescription(str(R.string.brand_tile_other), substring = true).performScrollTo().performClick()
        assertThat(picked).containsExactly(BrandChoice.SONY, BrandChoice.OTHER).inOrder()
    }

    @Test
    fun samsungLgAndRokuAreSelectableAndShowTheirSetup() {
        val picked = mutableListOf<BrandChoice>()
        rule.setThemed { BrandPickerScreen(onBack = {}, onSelect = { picked += it }) }
        listOf(R.string.brand_samsung, R.string.brand_lg, R.string.brand_roku).forEach {
            rule.onNodeWithContentDescription(str(it), substring = true).performScrollTo().assertIsEnabled().performClick()
        }
        rule.onNodeWithText(str(R.string.brand_coming_soon_note)).assertDoesNotExist()
        assertThat(picked).containsExactly(BrandChoice.SAMSUNG, BrandChoice.LG, BrandChoice.ROKU).inOrder()
    }

    @Test
    fun sonySetupShowsStepsThatCanBeTickedAndSearches() {
        var searches = 0
        var skips = 0
        var manual = 0
        rule.setThemed { BrandSetupScreen(BrandChoice.SONY, {}, { searches++ }, { skips++ }, { manual++ }) }
        rule.onNodeWithText(str(R.string.setup_title_sony)).assertExists()
        listOf(R.string.setup_sony_1, R.string.setup_sony_2, R.string.setup_sony_3, R.string.setup_sony_note)
            .forEach { rule.onNodeWithText(str(it)).performScrollTo().assertExists() }
        rule.onNodeWithText(str(R.string.setup_sony_2)).performScrollTo().assertIsOff().performClick()
        rule.onNodeWithText(str(R.string.setup_sony_2)).assertIsOn()
        rule.onNodeWithText(str(R.string.setup_search)).performScrollTo().performClick()
        rule.onNodeWithText(str(R.string.setup_skip)).performScrollTo().performClick()
        rule.onNodeWithText(str(R.string.devices_add_manual)).performScrollTo().performClick()
        assertThat(searches).isEqualTo(1)
        assertThat(skips).isEqualTo(1)
        assertThat(manual).isEqualTo(1)
    }

    @Test
    fun fireTvSetupReusesTheGuideWithReassurance() {
        rule.setThemed { BrandSetupScreen(BrandChoice.FIRE_TV, {}, {}, {}, {}) }
        rule.onNodeWithText(str(R.string.firetv_title)).assertExists()
        listOf(R.string.firetv_step_1, R.string.firetv_step_2, R.string.firetv_step_3, R.string.firetv_vega, R.string.firetv_safe)
            .forEach { rule.onNodeWithText(str(it)).performScrollTo().assertExists() }
        rule.onNodeWithText(str(R.string.firetv_step_1)).performScrollTo().performClick()
        rule.onNodeWithText(str(R.string.firetv_step_1)).assertIsOn()
    }

    @Test
    fun googleSetupMentionsTheCodeAndOldChromecasts() {
        rule.setThemed { BrandSetupScreen(BrandChoice.TCL, {}, {}, {}, {}) }
        rule.onNodeWithText(str(R.string.setup_title_google)).assertExists()
        rule.onNodeWithText(str(R.string.setup_google_2)).assertExists()
        rule.onNodeWithText(str(R.string.setup_google_note)).performScrollTo().assertExists()
    }

    @Test
    fun skySetupShowsTheSkyQChecklistAndNote() {
        var searches = 0
        rule.setThemed { BrandSetupScreen(BrandChoice.SKY, {}, { searches++ }, {}, {}) }
        rule.onNodeWithText(str(R.string.setup_title_sky)).assertExists()
        listOf(R.string.setup_sky_1, R.string.setup_sky_2, R.string.setup_sky_note)
            .forEach { rule.onNodeWithText(str(it)).performScrollTo().assertExists() }
        rule.onNodeWithText(str(R.string.setup_search)).performScrollTo().performClick()
        assertThat(searches).isEqualTo(1)
    }

    @Test
    fun skyTileIsSelectable() {
        val picked = mutableListOf<BrandChoice>()
        rule.setThemed { BrandPickerScreen(onBack = {}, onSelect = { picked += it }) }
        rule.onNodeWithContentDescription(str(R.string.brand_sky), substring = true).performScrollTo().assertIsEnabled().performClick()
        assertThat(picked).containsExactly(BrandChoice.SKY)
    }
}
