package app.remoto.ui

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import app.remoto.R
import app.remoto.core.model.ConnectionState
import app.remoto.core.model.RemoteKey
import app.remoto.core.model.TvBrand
import app.remoto.core.model.TvCapability
import app.remoto.core.model.TvDevice
import app.remoto.core.model.TvProtocol
import app.remoto.feature.remote.ConnectionUi
import app.remoto.feature.remote.NumericKeypad
import app.remoto.feature.remote.RemoteExtras
import app.remoto.feature.remote.RemoteScreen
import app.remoto.feature.remote.RemoteTab
import app.remoto.feature.remote.RemoteUiState
import app.remoto.feature.remote.TouchpadMode
import app.remoto.feature.remote.TouchpadPointer
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w411dp-h891dp")
class KeypadAndPointerUiTest {

    @get:Rule
    val rule = createComposeRule()

    private val keys = mutableListOf<RemoteKey>()
    private val pointer = mutableListOf<String>()
    private var done = 0

    private val device = TvDevice("tv-1", "Soggiorno", "192.168.1.40", TvProtocol.LG_WEBOS, TvBrand.LG)
    private val connected = RemoteUiState(
        device = device,
        connection = ConnectionState.Connected,
        connectionUi = ConnectionUi.CONNECTED,
        capabilities = setOf(TvCapability.KEYS, TvCapability.TEXT_INPUT, TvCapability.POINTER),
    )

    @Test
    fun `keypad digits send keys, show the number and clear it after a pause`() {
        rule.mainClock.autoAdvance = false
        rule.setThemed { NumericKeypad(onKey = { keys += it }, onDone = { done++ }) }
        rule.mainClock.advanceTimeBy(500)
        rule.onNodeWithTag("keypad_1").performClick()
        rule.onNodeWithTag("keypad_0").performClick()
        rule.onNodeWithTag("keypad_5").performClick()
        rule.mainClock.advanceTimeBy(500)
        assertThat(keys).containsExactly(RemoteKey.DIGIT_1, RemoteKey.DIGIT_0, RemoteKey.DIGIT_5).inOrder()
        rule.onNodeWithContentDescription(str(R.string.keypad_typed, "105")).assertIsDisplayed()

        rule.mainClock.advanceTimeBy(3_000)
        rule.onNodeWithContentDescription(str(R.string.keypad_empty)).assertIsDisplayed()

        rule.onNodeWithContentDescription(str(R.string.keypad_ok_go)).performClick()
        rule.mainClock.advanceTimeBy(200)
        assertThat(keys.last()).isEqualTo(RemoteKey.OK)
        assertThat(done).isEqualTo(1)
    }

    @Test
    fun `keypad opens from the quick row and sends digits`() {
        rule.setThemed {
            RemoteScreen(connected, onKey = { keys += it }, onSendText = {}, onLaunchApp = {}, onPower = {}, onOpenDevices = {}, onRetry = {}, onOpenFireTvGuide = {})
        }
        rule.onNodeWithContentDescription(str(R.string.keypad_open)).performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("keypad_7").performClick()
        rule.waitForIdle()
        assertThat(keys).containsExactly(RemoteKey.DIGIT_7)
    }

    @Test
    fun `touchpad shows the mode toggle with POINTER and taps click in pointer mode`() {
        var mode = TouchpadMode.ARROWS
        rule.setThemed {
            RemoteScreen(
                connected.copy(touchpadMode = TouchpadMode.POINTER),
                onKey = { keys += it }, onSendText = {}, onLaunchApp = {}, onPower = {}, onOpenDevices = {}, onRetry = {}, onOpenFireTvGuide = {},
                initialTab = RemoteTab.TOUCHPAD,
                extras = RemoteExtras(
                    pointer = TouchpadPointer(
                        onModeChange = { mode = it },
                        onMove = { dx, dy -> pointer += "move $dx $dy" },
                        onClick = { pointer += "click" },
                        onScroll = { dx, dy -> pointer += "scroll $dx $dy" },
                    ),
                ),
            )
        }
        rule.onNodeWithTag("touchpad_mode").assertIsDisplayed()
        rule.onNodeWithTag("touchpad_pointer_unsupported").assertDoesNotExist()
        rule.onNodeWithTag("touchpad").performTouchInput { click(center) }
        rule.waitForIdle()
        assertThat(pointer).contains("click")
        assertThat(keys).doesNotContain(RemoteKey.OK)

        rule.onNodeWithText(str(R.string.touchpad_mode_arrows)).performClick()
        assertThat(mode).isEqualTo(TouchpadMode.ARROWS)
    }

    @Test
    fun `touchpad without POINTER shows the hint and no toggle`() {
        rule.setThemed {
            RemoteScreen(
                connected.copy(capabilities = setOf(TvCapability.KEYS), touchpadMode = TouchpadMode.POINTER),
                onKey = { keys += it }, onSendText = {}, onLaunchApp = {}, onPower = {}, onOpenDevices = {}, onRetry = {}, onOpenFireTvGuide = {},
                initialTab = RemoteTab.TOUCHPAD,
            )
        }
        rule.onNodeWithTag("touchpad_mode").assertDoesNotExist()
        rule.onNodeWithText(str(R.string.touchpad_pointer_unsupported)).assertIsDisplayed()
        rule.onNodeWithTag("touchpad").performTouchInput { click(center) }
        rule.waitForIdle()
        assertThat(keys).contains(RemoteKey.OK)
    }
}
