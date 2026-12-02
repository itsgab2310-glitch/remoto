package app.remoto.ui

import android.app.Application
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.assertCountEquals
import app.remoto.R
import app.remoto.core.data.backup.BackupContents
import app.remoto.core.data.backup.BackupKind
import app.remoto.core.data.settings.AppSettings
import app.remoto.core.model.Favorite
import app.remoto.core.model.KnownApp
import app.remoto.core.model.Macro
import app.remoto.core.model.MacroStep
import app.remoto.feature.backup.BackupActions
import app.remoto.feature.backup.BackupScreen
import app.remoto.feature.backup.BackupUiState
import app.remoto.feature.backup.RestoreMode
import app.remoto.feature.favorites.FavoritesActions
import app.remoto.feature.favorites.FavoritesPanel
import app.remoto.feature.macros.MacroDraft
import app.remoto.feature.macros.MacroEditorActions
import app.remoto.feature.macros.MacroEditorScreen
import app.remoto.feature.macros.MacroEditorUiState
import app.remoto.feature.macros.MacroListActions
import app.remoto.feature.macros.MacroListScreen
import app.remoto.feature.macros.MacroListUiState
import app.remoto.feature.macros.MacroRunState
import app.remoto.feature.macros.MacroTemplate
import app.remoto.feature.onboarding.OnboardingScreen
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
class Phase6ScreensTest {

    @get:Rule
    val rule = createComposeRule()

    private val calls = mutableListOf<Any>()
    private val movie = Macro("m1", "Serata film", "movie", null, listOf(MacroStep.PowerOn, MacroStep.LaunchApp(KnownApp.NETFLIX)))

    @Test
    fun macroListRunsEditsAndAddsTemplates() {
        rule.setThemed {
            MacroListScreen(
                MacroListUiState(listOf(movie), loaded = true),
                MacroListActions(
                    onRun = { calls += "run:$it" },
                    onEdit = { calls += "edit:$it" },
                    onNew = { calls += "new" },
                    onAddTemplate = { t, name -> calls += "template:${t.name}:$name" },
                ),
            )
        }
        rule.onNodeWithContentDescription(str(R.string.macros_run, "Serata film")).performClick()
        rule.onNodeWithText("Serata film").performClick()
        rule.onNodeWithText(str(R.string.macros_new)).performScrollTo().performClick()
        val name = str(R.string.template_good_night)
        rule.onNodeWithContentDescription(str(R.string.macros_add_template, name)).performScrollTo().performClick()
        assertThat(calls).containsExactly("run:m1", "edit:m1", "new", "template:GOOD_NIGHT:$name").inOrder()
    }

    @Test
    fun macroListShowsProgressAndStop() {
        rule.setThemed {
            MacroListScreen(
                MacroListUiState(listOf(movie), run = MacroRunState.Running("m1", "Serata film", 0, 2), loaded = true),
                MacroListActions(onStop = { calls += "stop" }),
            )
        }
        rule.onNodeWithText(str(R.string.macros_running_step, 1, 2)).assertExists()
        rule.onNodeWithContentDescription(str(R.string.macros_stop, "Serata film")).performClick()
        assertThat(calls).containsExactly("stop")
    }

    @Test
    fun macroEditorEditsStepsAndSaves() {
        rule.setThemed {
            MacroEditorScreen(
                MacroEditorUiState(MacroDraft("m1", "Serata film", "movie", null, MacroTemplate.MOVIE_NIGHT.steps), isNew = false, loaded = true),
                MacroEditorActions(
                    onName = { calls += "name:$it" },
                    onMoveStep = { i, o -> calls += "move:$i:$o" },
                    onRemoveStep = { calls += "remove:$it" },
                    onAddStep = { calls += "add:$it" },
                    onSave = { calls += "save" },
                ),
            )
        }
        rule.onNodeWithContentDescription(str(R.string.editor_name)).performTextInput("!")
        rule.onAllNodesWithContentDescription(str(R.string.macros_move_down))[0].performScrollTo().performClick()
        rule.onAllNodesWithContentDescription(str(R.string.editor_remove_step))[3].performScrollTo().performClick()
        rule.onNodeWithText(str(R.string.editor_add_step)).performScrollTo().performClick()
        rule.onNodeWithText(str(R.string.step_type_power_off)).performClick()
        rule.onNodeWithText(str(R.string.action_save)).performScrollTo().performClick()
        assertThat(calls).containsExactly("name:!Serata film", "move:0:1", "remove:3", "add:${MacroStep.PowerOff}", "save").inOrder()
    }

    @Test
    fun macroEditorCannotSaveWithoutSteps() {
        rule.setThemed { MacroEditorScreen(MacroEditorUiState(MacroDraft("m", "Vuota"), isNew = true, loaded = true), MacroEditorActions()) }
        rule.onNodeWithText(str(R.string.editor_no_steps)).assertExists()
        rule.onNodeWithText(str(R.string.action_save)).performScrollTo().assertIsNotEnabled()
    }

    @Test
    fun onboardingSkipAndFinish() {
        var finished = 0
        rule.setThemed { OnboardingScreen(onFinish = { finished++ }) }
        rule.onNodeWithText(str(R.string.onboarding_1_title)).assertExists()
        rule.onNodeWithText(str(R.string.setup_skip)).performClick()
        assertThat(finished).isEqualTo(1)
        rule.onNodeWithText(str(R.string.onboarding_next)).performClick()
        rule.onNodeWithText(str(R.string.onboarding_next)).performClick()
        rule.onNodeWithText(str(R.string.onboarding_start)).performClick()
        assertThat(finished).isEqualTo(2)
    }

    @Test
    fun favoritesOpenAndEditMode() {
        val favorites = listOf(Favorite.App("a", KnownApp.NETFLIX), Favorite.Channel("c", "Rai 1", "1"))
        rule.setThemed {
            FavoritesPanel(
                favorites,
                FavoritesActions(
                    onOpen = { calls += "open:${it.id}" },
                    onRemove = { calls += "remove:$it" },
                    onMove = { id, o -> calls += "move:$id:$o" },
                ),
            )
        }
        rule.onNodeWithContentDescription(str(R.string.favorites_channel_cd, "1", "Rai 1")).performClick()
        // Long press enters edit mode: taps no longer open, move / remove controls appear.
        rule.onNodeWithContentDescription(str(R.string.app_launch_content_description, "Netflix")).performTouchInput { longClick() }
        rule.onNodeWithText(str(R.string.favorites_editing)).assertExists()
        rule.onNodeWithContentDescription(str(R.string.app_launch_content_description, "Netflix")).performClick()
        rule.onNodeWithContentDescription(str(R.string.favorites_remove, "Rai 1")).performClick()
        rule.onAllNodesWithContentDescription(str(R.string.favorites_move_after))[0].performClick()
        rule.onNodeWithText(str(R.string.action_done)).performClick()
        rule.onAllNodesWithContentDescription(str(R.string.favorites_remove, "Rai 1")).assertCountEquals(0)
        assertThat(calls).containsExactly("open:c", "remove:c", "move:a:1").inOrder()
    }

    @Test
    fun settingsHasScenesAndBackupEntries() {
        rule.setThemed {
            SettingsScreen(
                SettingsUiState(AppSettings(), savedTvCount = 1),
                SettingsActions(onOpenScenes = { calls += "scenes" }, onOpenBackup = { calls += "backup" }, onSkin = { calls += it }),
            )
        }
        rule.onNodeWithText(str(R.string.settings_backup)).performScrollTo().performClick()
        rule.onNodeWithText(str(R.string.settings_scenes)).performScrollTo().performClick()
        rule.onNodeWithText(str(R.string.skin_neon)).performScrollTo().performClick()
        assertThat(calls).containsExactly("backup", "scenes", app.remoto.core.data.settings.ThemeSkin.NEON).inOrder()
    }

    @Test
    fun backupScreenActionsAndPreview() {
        val contents = BackupContents(BackupKind.FULL, 0, macros = listOf(movie), settings = AppSettings())
        rule.setThemed {
            BackupScreen(
                BackupUiState(pending = contents, mode = RestoreMode.MERGE),
                BackupActions(onMode = { calls += it }, onConfirmRestore = { calls += "restore" }),
            )
        }
        rule.onNodeWithText(str(R.string.backup_mode_replace)).performClick()
        rule.onNodeWithText(str(R.string.backup_restore)).performClick()
        assertThat(calls).containsExactly(RestoreMode.REPLACE, "restore").inOrder()
    }

    @Test
    fun backupScreenButtons() {
        rule.setThemed {
            BackupScreen(BackupUiState(), BackupActions(onExport = { calls += "export" }, onImport = { calls += "import" }, onShareScenes = { calls += "share" }))
        }
        rule.onNodeWithText(str(R.string.backup_export_action)).performScrollTo().performClick()
        rule.onNodeWithText(str(R.string.backup_import_action)).performScrollTo().performClick()
        rule.onNodeWithText(str(R.string.backup_scenes_action)).performScrollTo().performClick()
        rule.onNodeWithText(str(R.string.backup_security)).performScrollTo().assertExists()
        assertThat(calls).containsExactly("export", "import", "share").inOrder()
    }
}
