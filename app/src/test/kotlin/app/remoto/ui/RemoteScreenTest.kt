package app.remoto.ui

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.unit.Density
import app.remoto.ui.theme.RemotoTheme
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import app.remoto.R
import app.remoto.core.input.contentDescriptionRes
import app.remoto.core.model.ConnectionState
import app.remoto.core.model.KnownApp
import app.remoto.core.model.RemoteKey
import app.remoto.core.model.TvBrand
import app.remoto.core.model.TvCapability
import app.remoto.core.model.TvDevice
import app.remoto.core.model.TvProtocol
import app.remoto.core.model.VolumeState
import app.remoto.feature.remote.ConnectionUi
import app.remoto.feature.remote.RemoteScreen
import app.remoto.feature.remote.RemoteUiState
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w411dp-h891dp")
class RemoteScreenTest {

    @get:Rule
    val rule = createComposeRule()

    private val keys = mutableListOf<RemoteKey>()
    private val apps = mutableListOf<KnownApp>()
    private val texts = mutableListOf<String>()
    private var powerClicks = 0

    private val device = TvDevice("tv-1", "Soggiorno", "192.168.1.40", TvProtocol.SONY_BRAVIA, TvBrand.SONY, model = "Bravia")
    private val allCaps = setOf(TvCapability.KEYS, TvCapability.TEXT_INPUT, TvCapability.APP_LAUNCH, TvCapability.VOLUME_STATE)
    private val connected = RemoteUiState(
        device = device,
        connection = ConnectionState.Connected,
        connectionUi = ConnectionUi.CONNECTED,
        capabilities = allCaps,
        volume = VolumeState(18, 100, false),
    )

    private fun show(state: RemoteUiState) = rule.setThemed {
        RemoteScreen(
            state = state,
            onKey = { keys += it },
            onSendText = { texts += it },
            onLaunchApp = { apps += it },
            onPower = { powerClicks++ },
            onOpenDevices = {},
            onRetry = {},
            onOpenFireTvGuide = {},
        )
    }

    private fun label(key: RemoteKey) = str(key.contentDescriptionRes)

    @Test
    fun rendersKeysAndInvokesCallbacks() {
        show(connected)
        rule.onNodeWithText("Soggiorno").assertExists()
        rule.onNodeWithContentDescription(label(RemoteKey.OK)).performClick()
        rule.onNodeWithContentDescription(label(RemoteKey.VOLUME_UP)).performScrollTo().performClick()
        rule.onNodeWithText(label(RemoteKey.HOME)).performScrollTo().performClick()
        rule.onNodeWithContentDescription(str(R.string.app_launch_content_description, KnownApp.NETFLIX.displayName))
            .performScrollTo()
            .performClick()
        rule.onNodeWithContentDescription(label(RemoteKey.POWER)).performClick()
        rule.waitForIdle()

        assertThat(keys).containsAtLeast(RemoteKey.OK, RemoteKey.VOLUME_UP, RemoteKey.HOME).inOrder()
        assertThat(apps).containsExactly(KnownApp.NETFLIX)
        assertThat(powerClicks).isEqualTo(1)
        rule.onNodeWithText(str(R.string.remote_volume_level, 18)).assertExists()
    }

    @Test
    fun hidesUnsupportedControls() {
        show(connected.copy(capabilities = setOf(TvCapability.KEYS), volume = null))
        rule.onAllNodesWithContentDescription(str(R.string.app_launch_content_description, KnownApp.NETFLIX.displayName))
            .assertCountEquals(0)
        rule.onAllNodesWithText(str(R.string.remote_tab_keyboard)).assertCountEquals(0)
        rule.onAllNodesWithText(str(R.string.remote_tab_touchpad)).assertCountEquals(1)
        // Volume level only when the TV reports it.
        rule.onAllNodesWithText(str(R.string.remote_volume_level, 18)).assertCountEquals(0)
        rule.onAllNodesWithText(str(R.string.remote_volume)).assertCountEquals(1)
    }

    @Test
    fun hidesKeysWhenOnlyTextInputIsSupported() {
        show(connected.copy(capabilities = setOf(TvCapability.TEXT_INPUT)))
        rule.onAllNodesWithContentDescription(label(RemoteKey.OK)).assertCountEquals(0)
        rule.onAllNodesWithText(str(R.string.remote_tab_keyboard)).assertCountEquals(1)
    }

    @Test
    fun statusLabelFollowsConnectionUi() {
        var state by mutableStateOf(connected)
        rule.setThemed {
            RemoteScreen(state, {}, {}, {}, {}, {}, {}, {})
        }
        ConnectionUi.entries.forEach { status ->
            state = connected.copy(connectionUi = status)
            rule.waitForIdle()
            val expected = str(R.string.remote_status_line, "Sony Bravia", str(status.labelRes))
            rule.onAllNodesWithText(expected).assertCountEquals(1)
        }
    }

    @Test
    fun keyboardTabSendsText() {
        show(connected)
        rule.onNodeWithText(str(R.string.remote_tab_keyboard)).performClick()
        rule.onNodeWithContentDescription(str(R.string.keyboard_hint)).performTextInput("ciao")
        rule.onNodeWithContentDescription(str(R.string.keyboard_send)).performClick()
        rule.onNodeWithText(label(RemoteKey.ENTER)).performClick()
        rule.waitForIdle()
        assertThat(texts).containsExactly("ciao")
        assertThat(keys).containsExactly(RemoteKey.ENTER)
    }

    @Test
    fun touchpadTapSendsOkAndSwipeSendsArrow() {
        show(connected)
        rule.onNodeWithText(str(R.string.remote_tab_touchpad)).performClick()
        rule.onNodeWithTag("touchpad").performTouchInput { click(center) }
        rule.waitForIdle()
        assertThat(keys).containsExactly(RemoteKey.OK)
        rule.onNodeWithTag("touchpad").performTouchInput { swipeUp(startY = bottom - 20f, endY = top + 20f, durationMillis = 200) }
        rule.waitForIdle()
        assertThat(keys.drop(1)).contains(RemoteKey.UP)
        assertThat(keys.drop(1).toSet()).containsExactly(RemoteKey.UP)
    }

    @Test
    fun leftHandedModeStillShowsEveryControl() {
        show(connected.copy(leftHandedMode = true, oneHandedMode = true))
        rule.onNodeWithContentDescription(label(RemoteKey.POWER)).assertExists()
        rule.onNodeWithContentDescription(label(RemoteKey.CHANNEL_UP)).assertExists()
        rule.onNodeWithContentDescription(label(RemoteKey.VOLUME_DOWN)).assertExists()
    }

    @Test
    fun worksWithLargeFontScale() {
        rule.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = 1.5f)) {
                RemotoTheme(reduceMotion = true) {
                    RemoteScreen(connected, { keys += it }, {}, { apps += it }, {}, {}, {}, {})
                }
            }
        }
        rule.onNodeWithText(label(RemoteKey.MENU)).performScrollTo().performClick()
        rule.onNodeWithText(str(R.string.remote_volume_level, 18)).performScrollTo().assertIsDisplayed()
        rule.onNodeWithContentDescription(str(R.string.app_launch_content_description, KnownApp.YOUTUBE.displayName))
            .performScrollTo()
            .performClick()
        rule.waitForIdle()
        assertThat(keys).containsExactly(RemoteKey.MENU)
        assertThat(apps).containsExactly(KnownApp.YOUTUBE)
    }

    @Test
    @Config(qualifiers = "w320dp-h700dp")
    fun navPillsNeverWrapMidWordOnNarrowScreens() {
        rule.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = 1.3f)) {
                RemotoTheme(reduceMotion = true) {
                    RemoteScreen(connected.copy(oneHandedMode = true), { keys += it }, {}, {}, {}, {}, {}, {})
                }
            }
        }
        listOf(RemoteKey.BACK, RemoteKey.HOME, RemoteKey.MENU).forEach { key ->
            val matcher = androidx.compose.ui.test.hasText(label(key)) or androidx.compose.ui.test.hasContentDescription(label(key))
            val node = rule.onAllNodes(matcher, useUnmergedTree = true).onFirst()
            node.assertExists()
            val semantics = node.fetchSemanticsNode()
            if (semantics.config.contains(androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult)) {
                val layouts = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
                semantics.config[androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
                assertThat(layouts.single().lineCount).isEqualTo(1)
            }
        }
    }
}
