package app.remoto.ui

import android.app.Application
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.assertCountEquals
import app.remoto.R
import app.remoto.core.model.DiscoveredTv
import app.remoto.core.model.DiscoverySource
import app.remoto.core.model.TvBrand
import app.remoto.core.model.TvDevice
import app.remoto.core.model.TvProtocol
import app.remoto.feature.devices.AddManualScreen
import app.remoto.feature.devices.AddManualUiState
import app.remoto.feature.devices.DevicesActions
import app.remoto.feature.devices.DevicesScreen
import app.remoto.feature.devices.DevicesUiState
import app.remoto.feature.devices.ManualProbeResult
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w411dp-h891dp")
class DevicesScreenTest {

    @get:Rule
    val rule = createComposeRule()

    private val saved = TvDevice("tv-1", "Soggiorno", "192.168.1.40", TvProtocol.ANDROID_TV_REMOTE_V2, TvBrand.SONY, model = "XR-55A80L")
    private val found = DiscoveredTv("BRAVIA XR", "192.168.1.50", TvProtocol.ANDROID_TV_REMOTE_V2, TvBrand.SONY, source = DiscoverySource.MDNS)

    @Test
    fun showsSavedDiscoveredAndManualButton() {
        val selected = mutableListOf<String>()
        val added = mutableListOf<DiscoveredTv>()
        var manual = 0
        var settings = 0
        rule.setThemed {
            DevicesScreen(
                DevicesUiState(saved = listOf(saved), discovered = listOf(found), isScanning = true, isLoading = false),
                DevicesActions(
                    onSelect = { selected += it },
                    onAddDiscovered = { added += it },
                    onAddManual = { manual++ },
                    onOpenSettings = { settings++ },
                ),
            )
        }
        rule.onNodeWithText(str(R.string.devices_title)).assertExists()
        rule.onNodeWithText("Soggiorno").performClick()
        rule.onNodeWithText(str(R.string.devices_found_title)).assertExists()
        rule.onNodeWithText("BRAVIA XR").assertExists()
        rule.onNodeWithText(str(R.string.action_add)).performScrollTo().performClick()
        rule.onNodeWithText(str(R.string.devices_add_manual)).performScrollTo().performClick()
        rule.onNodeWithContentDescription(str(R.string.devices_settings)).performClick()
        rule.onNodeWithText(str(R.string.devices_privacy)).assertExists()
        assertThat(selected).containsExactly("tv-1")
        assertThat(added).containsExactly(found)
        assertThat(manual).isEqualTo(1)
        assertThat(settings).isEqualTo(1)
    }

    @Test
    fun emptyStateIsFriendlyAndOffersManualEntry() {
        var manual = 0
        var addTv = 0
        rule.setThemed { DevicesScreen(DevicesUiState(isLoading = false), DevicesActions(onAddManual = { manual++ }, onAddTv = { addTv++ })) }
        rule.onNodeWithText(str(R.string.devices_add_tv)).performScrollTo().performClick()
        assertThat(addTv).isEqualTo(1)
        rule.onNodeWithText(str(R.string.devices_empty_title)).assertExists()
        rule.onNodeWithText(str(R.string.devices_empty_body)).assertExists()
        rule.onAllNodesWithText(str(R.string.devices_found_title)).assertCountEquals(0)
        rule.onNodeWithText(str(R.string.devices_add_manual)).performScrollTo().performClick()
        assertThat(manual).isEqualTo(1)
    }

    /**
     * The overflow menu opens the actions; delete asks for confirmation. (The rename dialog is not driven here:
     * a text field inside a Dialog window never gets idle under Robolectric.)
     */
    @Test
    fun overflowMenuOffersActionsAndConfirmsDelete() {
        val deleted = mutableListOf<String>()
        val repaired = mutableListOf<String>()
        rule.setThemed {
            DevicesScreen(
                DevicesUiState(saved = listOf(saved), isLoading = false),
                DevicesActions(onDelete = { deleted += it }, onRepair = { repaired += it }),
            )
        }
        val more = str(R.string.devices_more_actions, "Soggiorno")
        rule.onNodeWithContentDescription(more).performClick()
        rule.onNodeWithText(str(R.string.devices_rename)).assertExists()
        rule.onNodeWithText(str(R.string.devices_change_icon)).assertExists()
        rule.onNodeWithText(str(R.string.devices_repair)).performClick()
        assertThat(repaired).containsExactly("tv-1")

        rule.onNodeWithContentDescription(more).performClick()
        rule.onNodeWithText(str(R.string.devices_delete)).performClick()
        rule.onNodeWithText(str(R.string.devices_delete_title, "Soggiorno")).assertExists()
        assertThat(deleted).isEmpty()
        rule.onNodeWithText(str(R.string.devices_delete)).performClick()
        assertThat(deleted).containsExactly("tv-1")
    }

    @Test
    fun addManualShowsValidationAndTips() {
        var probes = 0
        rule.setThemed {
            AddManualScreen(
                AddManualUiState("192.168", showInvalidAddress = true, result = ManualProbeResult.NothingFound),
                onBack = {},
                onInputChange = {},
                onProbe = { probes++ },
                onSave = {},
            )
        }
        rule.onNodeWithText(str(R.string.manual_invalid_address)).assertExists()
        rule.onNodeWithText(str(R.string.manual_nothing_found)).assertExists()
        rule.onNodeWithText(str(R.string.manual_tip_wifi)).assertExists()
        rule.onNodeWithText(str(R.string.manual_probe)).performClick()
        assertThat(probes).isEqualTo(1)
    }
}
