package app.remoto.feature.settings

import app.cash.turbine.test
import app.remoto.core.data.settings.ThemeSkin
import app.remoto.core.model.TvProtocol
import app.remoto.feature.devices.ForgetTvs
import app.remoto.testing.FakeCredentialStore
import app.remoto.testing.FakeFactory
import app.remoto.testing.FakeTvRepository
import app.remoto.testing.MainDispatcherRule
import app.remoto.testing.fakeSettings
import app.remoto.testing.sessionManager
import app.remoto.testing.tvDevice
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test

class SettingsViewModelTest {

    @get:Rule
    val main = MainDispatcherRule()

    private val repository = FakeTvRepository(listOf(tvDevice(id = "a"), tvDevice(id = "b", host = "192.168.1.41")))
    private val credentials = FakeCredentialStore()
    private val settings = fakeSettings()

    private fun TestScope.viewModel() = SettingsViewModel(
        settings,
        repository,
        ForgetTvs(repository, credentials, sessionManager(FakeFactory(TvProtocol.ANDROID_TV_REMOTE_V2)), settings),
    )

    @Test
    fun `setters persist and are reflected in the state`() = runTest {
        val vm = viewModel()
        vm.uiState.test {
            assertThat(awaitItem().savedTvCount).isEqualTo(2)
            vm.setHapticIntensity(150)
            assertThat(awaitItem().settings.hapticIntensity).isEqualTo(100)
            vm.setVolumeKeysControlTv(false)
            assertThat(awaitItem().settings.volumeKeysControlTv).isFalse()
            vm.setLeftHandedMode(true)
            assertThat(awaitItem().settings.leftHandedMode).isTrue()
            vm.setOneHandedMode(true)
            assertThat(awaitItem().settings.oneHandedMode).isTrue()
            vm.setThemeSkin(ThemeSkin.AMOLED)
            assertThat(awaitItem().settings.themeSkin).isEqualTo(ThemeSkin.AMOLED)
            vm.setAccentColor(0xFF6750A4)
            assertThat(awaitItem().settings.accentColor).isEqualTo(0xFF6750A4)
            vm.setRemoteNotification(true)
            assertThat(awaitItem().settings.remoteNotification).isTrue()
            vm.setNotificationOnLockScreen(false)
            assertThat(awaitItem().settings.notificationOnLockScreen).isFalse()
        }
    }

    @Test
    fun `forget all deletes every TV and its secrets`() = runTest {
        val vm = viewModel()
        vm.events.test {
            vm.forgetAllTvs()
            assertThat(awaitItem()).isEqualTo(SettingsEvent.AllTvsForgotten)
        }
        assertThat(repository.state.value).isEmpty()
        assertThat(credentials.removedScopes).containsExactly("androidtv/a", "bravia:a", "androidtv/b", "bravia:b")
    }
}
