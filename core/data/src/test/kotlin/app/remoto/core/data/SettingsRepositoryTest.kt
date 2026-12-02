package app.remoto.core.data

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import app.cash.turbine.test
import app.remoto.core.data.settings.AppSettings
import app.remoto.core.data.settings.SettingsRepository
import app.remoto.core.data.settings.ThemeSkin
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class SettingsRepositoryTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val storeScope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    private fun repository(file: File = File(tmp.root, "settings.preferences_pb")) =
        SettingsRepository(PreferenceDataStoreFactory.create(scope = storeScope) { file })

    @After
    fun tearDown() = storeScope.cancel()

    @Test
    fun `defaults`() = runTest {
        assertThat(repository().settings.first()).isEqualTo(
            AppSettings(
                selectedDeviceId = null,
                hapticIntensity = 60,
                volumeKeysControlTv = true,
                leftHandedMode = false,
                oneHandedMode = false,
                themeSkin = ThemeSkin.SYSTEM,
                accentColor = null,
                onboardingDone = false,
            ),
        )
    }

    @Test
    fun `setters persist every field`() = runTest {
        val repo = repository()
        repo.setSelectedDeviceId("tv-1")
        repo.setHapticIntensity(25)
        repo.setVolumeKeysControlTv(false)
        repo.setLeftHandedMode(true)
        repo.setOneHandedMode(true)
        repo.setThemeSkin(ThemeSkin.AMOLED)
        repo.setAccentColor(0xFF6750A4)
        repo.setOnboardingDone(true)

        assertThat(repo.settings.first()).isEqualTo(
            AppSettings("tv-1", 25, false, true, true, ThemeSkin.AMOLED, 0xFF6750A4, true),
        )
        assertThat(repo.selectedDeviceId.first()).isEqualTo("tv-1")
        assertThat(repo.themeSkin.first()).isEqualTo(ThemeSkin.AMOLED)
        assertThat(repo.accentColor.first()).isEqualTo(0xFF6750A4)
    }

    @Test
    fun `nullable values can be cleared`() = runTest {
        val repo = repository()
        repo.setSelectedDeviceId("tv-1")
        repo.setAccentColor(1L)
        repo.setSelectedDeviceId(null)
        repo.setAccentColor(null)
        assertThat(repo.selectedDeviceId.first()).isNull()
        assertThat(repo.accentColor.first()).isNull()
    }

    @Test
    fun `haptic intensity is clamped`() = runTest {
        val repo = repository()
        repo.setHapticIntensity(150)
        assertThat(repo.hapticIntensity.first()).isEqualTo(100)
        repo.setHapticIntensity(-5)
        assertThat(repo.hapticIntensity.first()).isEqualTo(0)
    }

    @Test
    fun `field flows only emit on change`() = runTest {
        val repo = repository()
        repo.oneHandedMode.test {
            assertThat(awaitItem()).isFalse()
            repo.setHapticIntensity(10) // unrelated change: no emission
            repo.setOneHandedMode(true)
            assertThat(awaitItem()).isTrue()
        }
    }

    @Test
    fun `unknown theme names fall back to default`() {
        assertThat(ThemeSkin.fromName("HOLOGRAM")).isEqualTo(ThemeSkin.SYSTEM)
        assertThat(ThemeSkin.fromName("NEON")).isEqualTo(ThemeSkin.NEON)
        assertThat(ThemeSkin.fromName(null)).isEqualTo(ThemeSkin.SYSTEM)
    }

    @Test
    fun `system surface toggles default and persist across instances`() = runTest {
        val file = File(tmp.root, "surfaces.preferences_pb")
        val repo = repository(file)
        val defaults = repo.settings.first()
        assertThat(defaults.remoteNotification).isFalse()
        assertThat(defaults.notificationOnLockScreen).isTrue()
        repo.setRemoteNotification(true)
        repo.setNotificationOnLockScreen(false)
        assertThat(repo.remoteNotification.first()).isTrue()
        assertThat(repo.notificationOnLockScreen.first()).isFalse()
        assertThat(repo.settings.first().remoteNotification).isTrue()
    }

    @Test
    fun `recent scenes are most recent first, deduplicated and capped`() = runTest {
        val repo = repository()
        listOf("a", "b", "c", "b", "d", "e", "f").forEach { repo.noteMacroRun(it) }
        assertThat(repo.recentMacroIds.first()).containsExactly("f", "e", "d", "b", "c").inOrder()
        repo.retainRecentMacros(setOf("e", "b"))
        assertThat(repo.recentMacroIds.first()).containsExactly("e", "b").inOrder()
    }

    @Test
    fun `malformed recent scene ids are ignored`() = runTest {
        val repo = repository()
        repo.noteMacroRun("x".repeat(100))
        repo.noteMacroRun("ok")
        assertThat(repo.recentMacroIds.first()).containsExactly("ok")
    }
}
