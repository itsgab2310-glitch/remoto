package app.remoto.ui

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import app.remoto.R
import app.remoto.core.model.PairingMethod
import app.remoto.core.model.TvBrand
import app.remoto.core.model.TvDevice
import app.remoto.core.model.TvProtocol
import app.remoto.core.ui.UiError
import app.remoto.feature.pairing.CodeFormat
import app.remoto.feature.pairing.PairingScreen
import app.remoto.feature.pairing.PairingStep
import app.remoto.feature.pairing.PairingUiState
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w411dp-h891dp")
class PairingScreenTest {

    @get:Rule
    val rule = createComposeRule()

    private val tv = TvDevice("tv-1", "Soggiorno", "192.168.1.40", TvProtocol.ANDROID_TV_REMOTE_V2, TvBrand.SONY)
    private val enterCode = PairingUiState(tv, PairingStep.ENTER_CODE, PairingMethod.CODE_ON_TV, CodeFormat.HEX_6)
    private var submits = 0
    private var retries = 0
    private var newCodes = 0

    @Test
    fun typingTheFullCodeSanitizesAndSubmits() {
        var state by mutableStateOf(enterCode)
        rule.setThemed {
            PairingScreen(
                state = state,
                onBack = {},
                onCodeChange = { state = state.copy(code = CodeFormat.HEX_6.sanitize(it)) },
                onSubmit = { submits++ },
                onRequestNewCode = { newCodes++ },
                onRetry = {},
            )
        }
        rule.onNodeWithText(str(R.string.pairing_title_code)).assertExists()
        rule.onNodeWithContentDescription(str(R.string.pairing_code_label)).performTextInput("a1b2c3")
        rule.waitForIdle()
        assertThat(state.code).isEqualTo("A1B2C3")
        assertThat(submits).isEqualTo(1)
        rule.onNodeWithText(str(R.string.pairing_connect)).assertIsEnabled().performClick()
        rule.onNodeWithText(str(R.string.pairing_show_code_again)).performScrollTo().performClick()
        assertThat(submits).isEqualTo(2)
        assertThat(newCodes).isEqualTo(1)
    }

    @Test
    fun wrongCodeShowsTheWarningCard() {
        rule.setThemed {
            PairingScreen(enterCode.copy(error = UiError.PAIRING_REJECTED), {}, {}, {}, {}, {})
        }
        rule.onNodeWithText(str(UiError.PAIRING_REJECTED.messageRes)).assertExists()
    }

    @Test
    fun acceptOnTvShowsTheFireTvGuide() {
        rule.setThemed {
            PairingScreen(
                PairingUiState(tv.copy(protocol = TvProtocol.FIRE_TV, brand = TvBrand.AMAZON), PairingStep.ACCEPT_ON_TV, PairingMethod.ACCEPT_ON_TV),
                {}, {}, {}, {}, {},
            )
        }
        rule.onNodeWithText(str(R.string.firetv_title)).assertExists()
        listOf(R.string.firetv_step_1, R.string.firetv_step_2, R.string.firetv_step_3, R.string.firetv_safe, R.string.firetv_cancel_hint, R.string.firetv_vega)
            .forEach { rule.onNodeWithText(str(it)).assertExists() }
        rule.onNodeWithText(str(R.string.pairing_waiting_tv)).assertExists()
    }

    @Test
    fun adbDisabledShowsTheGuideAndRetries() {
        rule.setThemed {
            PairingScreen(
                PairingUiState(tv.copy(protocol = TvProtocol.FIRE_TV), PairingStep.CONNECTING, error = UiError.ADB_DISABLED),
                {}, {}, {}, {}, { retries++ },
            )
        }
        rule.onNodeWithText(str(R.string.error_adb_disabled)).assertExists()
        rule.onNodeWithText(str(R.string.firetv_step_2)).assertExists()
        rule.onNodeWithText(str(R.string.action_retry)).performScrollTo().performClick()
        assertThat(retries).isEqualTo(1)
    }

    @Test
    fun pairedShowsSuccess() {
        rule.setThemed { PairingScreen(enterCode.copy(step = PairingStep.PAIRED), {}, {}, {}, {}, {}) }
        rule.onNodeWithText(str(R.string.pairing_success)).assertExists()
    }

    @Test
    fun fireTvShowsItsGuideRightAwayWhileConnecting() {
        rule.setThemed {
            PairingScreen(PairingUiState(tv.copy(protocol = TvProtocol.FIRE_TV, brand = TvBrand.AMAZON), PairingStep.REQUESTING_CODE), {}, {}, {}, {}, {})
        }
        rule.onNodeWithText(str(R.string.firetv_title)).assertExists()
        rule.onNodeWithText(str(R.string.pairing_title_connecting)).assertDoesNotExist()
        rule.onNodeWithText(str(R.string.pairing_requesting_code)).assertDoesNotExist()
        rule.onNodeWithText(str(R.string.firetv_safe)).performScrollTo().assertIsDisplayed()
        rule.onNodeWithText(str(R.string.pairing_waiting_tv)).performScrollTo().assertIsDisplayed()
    }

    @Test
    fun acceptOnTvTvsNeverSayTheyAskForACode() {
        rule.setThemed {
            PairingScreen(PairingUiState(tv.copy(protocol = TvProtocol.SAMSUNG_TIZEN, brand = TvBrand.SAMSUNG), PairingStep.REQUESTING_CODE), {}, {}, {}, {}, {})
        }
        rule.onNodeWithText(str(R.string.pairing_connecting_to_tv)).assertExists()
        rule.onNodeWithText(str(R.string.pairing_requesting_code)).assertDoesNotExist()
    }
}
