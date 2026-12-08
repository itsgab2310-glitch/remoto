package app.remoto.feature.devices

import app.remoto.core.data.network.NetworkMemory
import app.remoto.core.data.sleep.SleepTimerStore
import app.remoto.core.model.Macro
import app.remoto.core.model.MacroStep
import app.remoto.core.model.TvProtocol
import app.remoto.feature.sleep.SleepTimer
import app.remoto.testing.FakeCredentialStore
import app.remoto.testing.FakeMacroRepository
import app.remoto.testing.FakePreferencesDataStore
import app.remoto.testing.FakeSleepScheduler
import app.remoto.testing.FakeTvRepository
import app.remoto.testing.fakeSettings
import app.remoto.testing.forgetTvs
import app.remoto.testing.tvDevice
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Test

class ForgetTvsTest {
    private val fire1 = tvDevice(id = "fire-1", host = "192.168.1.60", protocol = TvProtocol.FIRE_TV)
    private val fire2 = tvDevice(id = "fire-2", host = "192.168.1.61", protocol = TvProtocol.FIRE_TV)
    private val sony = tvDevice(id = "sony", host = "192.168.1.62", protocol = TvProtocol.SONY_BRAVIA)
        .copy(secondaryProtocols = listOf(TvProtocol.ANDROID_TV_REMOTE_V2))
    private val credentials = FakeCredentialStore()
    private val settings = fakeSettings()
    private val network = NetworkMemory(FakePreferencesDataStore())
    private val scheduler = FakeSleepScheduler()
    private val sleepTimer = SleepTimer(SleepTimerStore(FakePreferencesDataStore()), scheduler)
    private val macros = FakeMacroRepository(
        listOf(
            Macro("m1", "Film", deviceId = "fire-1", steps = listOf(MacroStep.PowerOn)),
            Macro("m2", "Altro", deviceId = "sony", steps = listOf(MacroStep.PowerOn)),
        ),
    )

    private fun TestScope.forget(repository: FakeTvRepository) =
        forgetTvs(repository, credentials, settings, macros, network, sleepTimer)

    @Test
    fun `forgetting a TV removes its network, timer and scene binding`() = runTest {
        val repository = FakeTvRepository(listOf(fire1, fire2, sony))
        network.remember("fire-1", "net-a")
        network.remember("sony", "net-a")
        sleepTimer.start("fire-1", 30, fadeVolume = false, now = 0)

        forget(repository).forget("fire-1")

        assertThat(repository.state.value.map { it.id }).containsExactly("fire-2", "sony")
        assertThat(network.current()).containsExactly("sony", "net-a")
        assertThat(sleepTimer.state.first()).isNull()
        assertThat(scheduler.cancels).isEqualTo(1)
        // The scene is kept and falls back to the selected TV; others are untouched.
        assertThat(macros.state.value.map { it.id to it.deviceId }).containsExactly("m1" to null, "m2" to "sony")
    }

    @Test
    fun `a timer for another TV keeps running`() = runTest {
        sleepTimer.start("sony", 30, fadeVolume = false, now = 0)
        forget(FakeTvRepository(listOf(fire1, sony))).forget("fire-1")
        assertThat(sleepTimer.state.first()?.deviceId).isEqualTo("sony")
        assertThat(scheduler.cancels).isEqualTo(0)
    }

    @Test
    fun `the shared Fire TV key stays while another Fire TV is saved and goes with the last one`() = runTest {
        val forgetTvs = forget(FakeTvRepository(listOf(fire1, fire2, sony)))
        forgetTvs.forget("fire-1")
        assertThat(credentials.removedScopes).doesNotContain("firetv")

        forgetTvs.forget("fire-2")
        assertThat(credentials.removedScopes).contains("firetv")
        // The Sony still uses the Android TV client certificate.
        assertThat(credentials.removedScopes).doesNotContain("androidtv")
    }

    @Test
    fun `the shared Android TV certificate goes with the last TV speaking Android TV Remote`() = runTest {
        val forgetTvs = forget(FakeTvRepository(listOf(fire1, sony)))
        forgetTvs.forget("sony")
        assertThat(credentials.removedScopes).containsExactly("androidtv/sony", "bravia:sony", "androidtv")
    }

    @Test
    fun `forget all wipes every shared identity`() = runTest {
        val repository = FakeTvRepository(listOf(fire1, sony))
        forget(repository).forgetAll()
        assertThat(repository.state.value).isEmpty()
        assertThat(credentials.removedScopes).containsAtLeast("firetv", "androidtv")
    }

    @Test
    fun `shared scopes follow primary and secondary protocols`() {
        assertThat(ForgetTvs.sharedScopes(fire1)).containsExactly("firetv")
        assertThat(ForgetTvs.sharedScopes(sony)).containsExactly("androidtv")
        assertThat(ForgetTvs.sharedScopes(tvDevice(protocol = TvProtocol.SAMSUNG_TIZEN))).isEmpty()
    }
}
