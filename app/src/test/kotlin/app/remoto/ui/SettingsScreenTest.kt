package app.remoto.ui

import android.app.Application
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import app.remoto.R
import app.remoto.core.data.settings.AppSettings
import app.remoto.core.data.settings.ThemeSkin
import app.remoto.feature.settings.SettingsActions
import app.remoto.feature.settings.SettingsScreen
import app.remoto.feature.settings.SettingsUiState
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w411dp-h891dp")
class SettingsScreenTest {

    @get:Rule
    val rule = createComposeRule()

    private val calls = mutableListOf<Any>()

    private fun show(state: SettingsUiState = SettingsUiState(AppSettings(), savedTvCount = 2)) = rule.setThemed {
        SettingsScreen(
            state,
            SettingsActions(
                onVolumeKeys = { calls += "volumeKeys" to it },
                onLeftHanded = { calls += "leftHanded" to it },
                onOneHanded = { calls += "oneHanded" to it },
                onSkin = { calls += it },
                onAccent = { calls += "accent" to it },
                onForgetAll = { calls += "forgetAll" },
                onRemoteNotification = { calls += "notification" to it },
                onNotificationOnLockScreen = { calls += "lockScreen" to it },
            ),
        )
    }

    @Test
    fun togglesInvokeCallbacks() {
        show()
        rule.onNodeWithText(str(R.string.settings_volume_keys)).performClick()
        rule.onNodeWithText(str(R.string.settings_left_handed)).performClick()
        rule.onNodeWithText(str(R.string.settings_one_handed)).performClick()
        assertThat(calls).containsExactly("volumeKeys" to false, "leftHanded" to true, "oneHanded" to true).inOrder()
    }

    @Test
    fun accentAndSkinInvokeCallbacks() {
        show()
        rule.onNodeWithContentDescription(str(R.string.accent_mint)).performScrollTo().performClick()
        rule.onNodeWithText(str(R.string.skin_amoled)).performScrollTo().performClick()
        assertThat(calls).containsExactly("accent" to 0xFF5DD3B6, ThemeSkin.AMOLED).inOrder()
    }

    @Test
    fun forgetAllAsksForConfirmation() {
        show()
        rule.onNodeWithText(str(R.string.settings_forget_all)).performScrollTo().performClick()
        assertThat(calls).isEmpty()
        rule.onNodeWithText(str(R.string.settings_forget_confirm)).performClick()
        assertThat(calls).containsExactly("forgetAll")
    }

    @Test
    fun forgetAllIsDisabledWithoutTvs() {
        show(SettingsUiState(AppSettings(), savedTvCount = 0))
        rule.onNodeWithText(str(R.string.settings_forget_all)).performScrollTo().assertIsNotEnabled()
    }

    @Test
    fun notificationRemoteToggles() {
        show()
        rule.onAllNodesWithText(str(R.string.settings_notification_lock_screen)).assertCountEquals(0)
        rule.onNodeWithText(str(R.string.settings_remote_notification)).performScrollTo().performClick()
        assertThat(calls).containsExactly("notification" to true)
    }

    @Test
    fun lockScreenToggleShowsOnlyWithTheNotification() {
        show(SettingsUiState(AppSettings(remoteNotification = true), savedTvCount = 1))
        rule.onNodeWithText(str(R.string.settings_notification_lock_screen)).performScrollTo().performClick()
        assertThat(calls).containsExactly("lockScreen" to false)
    }
}
