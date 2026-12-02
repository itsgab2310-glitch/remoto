package app.remoto.feature.backup

import app.remoto.core.data.backup.BackupError
import app.remoto.core.data.backup.BackupKind
import app.remoto.core.data.backup.BackupParseResult
import app.remoto.core.data.favorites.FavoritesRepository
import app.remoto.core.data.settings.ThemeSkin
import app.remoto.core.model.Favorite
import app.remoto.core.model.KnownApp
import app.remoto.core.model.Macro
import app.remoto.core.model.MacroStep
import app.remoto.core.model.TvProtocol
import app.remoto.feature.devices.ForgetTvs
import app.remoto.testing.FakeCredentialStore
import app.remoto.testing.FakeFactory
import app.remoto.testing.FakeMacroRepository
import app.remoto.testing.FakePreferencesDataStore
import app.remoto.testing.FakeTvRepository
import app.remoto.testing.fakeSettings
import app.remoto.testing.sessionManager
import app.remoto.testing.tvDevice
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Test

class BackupManagerTest {

    private class Env(scope: TestScope) {
        val tvs = FakeTvRepository(listOf(tvDevice(id = "tv-1", mac = "AA:BB:CC:DD:EE:FF").copy(lastConnectedAt = 5L)))
        val macros = FakeMacroRepository(listOf(Macro("m1", "Serata film", "movie", "tv-1", listOf(MacroStep.PowerOn, MacroStep.LaunchApp(KnownApp.NETFLIX)))))
        val favorites = FavoritesRepository(FakePreferencesDataStore())
        val settings = fakeSettings()
        val credentials = FakeCredentialStore()
        val manager = BackupManager(
            tvs,
            macros,
            favorites,
            settings,
            ForgetTvs(tvs, credentials, scope.sessionManager(FakeFactory(TvProtocol.ANDROID_TV_REMOTE_V2)), settings),
        )
    }

    @Test
    fun `export contains everything but secrets`() = runTest {
        val env = Env(this)
        env.favorites.add(Favorite.Channel("f", "Rai 1", "1"))
        env.settings.setThemeSkin(ThemeSkin.NEON)
        val text = env.manager.exportAll(now = 42)
        val contents = (env.manager.parse(text) as BackupParseResult.Ok).contents
        assertThat(contents.tvs.map { it.id }).containsExactly("tv-1")
        assertThat(contents.macros.map { it.name }).containsExactly("Serata film")
        assertThat(contents.favorites).hasSize(1)
        assertThat(contents.settings?.themeSkin).isEqualTo(ThemeSkin.NEON)
        listOf("androidtv/", "bravia:", "psk", "token", "certificate", "secret").forEach { assertThat(text.lowercase()).doesNotContain(it) }
    }

    @Test
    fun `scenes export round trips into another phone`() = runTest {
        val source = Env(this)
        val text = source.manager.exportScenes()
        val target = Env(this)
        target.macros.replaceAll(emptyList())
        val contents = (target.manager.parse(text) as BackupParseResult.Ok).contents
        assertThat(contents.kind).isEqualTo(BackupKind.SCENES)
        target.manager.restore(contents, RestoreMode.MERGE)
        assertThat(target.macros.getAll().map { it.id }).containsExactly("m1")
    }

    @Test
    fun `merge adds only what is missing`() = runTest {
        val env = Env(this)
        val text = env.manager.exportAll()
        env.tvs.state.value = env.tvs.state.value.map { it.copy(name = "Renamed") }
        env.macros.save(Macro("m2", "Mia", steps = listOf(MacroStep.PowerOff)))
        env.settings.setLeftHandedMode(true)
        env.manager.restore((env.manager.parse(text) as BackupParseResult.Ok).contents, RestoreMode.MERGE)
        assertThat(env.tvs.state.value.single().name).isEqualTo("Renamed")
        assertThat(env.macros.getAll().map { it.id }).containsExactly("m1", "m2")
        assertThat(env.settings.settings.first().leftHandedMode).isTrue()
    }

    @Test
    fun `replace makes the app match the file and forgets other TVs with their secrets`() = runTest {
        val env = Env(this)
        val text = env.manager.exportAll()
        env.tvs.upsert(tvDevice(id = "tv-9", host = "192.168.1.99"))
        env.macros.save(Macro("m2", "Mia", steps = listOf(MacroStep.PowerOff)))
        env.settings.setLeftHandedMode(true)
        env.manager.restore((env.manager.parse(text) as BackupParseResult.Ok).contents, RestoreMode.REPLACE)
        assertThat(env.tvs.state.value.map { it.id }).containsExactly("tv-1")
        assertThat(env.tvs.state.value.single().lastConnectedAt).isEqualTo(5L)
        assertThat(env.credentials.removedScopes).containsExactly("androidtv/tv-9", "bravia:tv-9")
        assertThat(env.macros.getAll().map { it.id }).containsExactly("m1")
        assertThat(env.settings.settings.first().leftHandedMode).isFalse()
    }

    @Test
    fun `replace drops the secrets of a TV whose address changes, keeps them otherwise`() = runTest {
        val env = Env(this)
        val text = env.manager.exportAll()
        val moved = env.manager.parse(text) as BackupParseResult.Ok
        val contents = moved.contents.copy(tvs = moved.contents.tvs.map { it.copy(host = "192.168.1.200") })
        env.manager.restore(contents, RestoreMode.REPLACE)
        assertThat(env.credentials.removedScopes).containsExactly("androidtv/tv-1", "bravia:tv-1")
        assertThat(env.tvs.state.value.single().host).isEqualTo("192.168.1.200")

        val sameHost = Env(this)
        sameHost.manager.restore((sameHost.manager.parse(sameHost.manager.exportAll()) as BackupParseResult.Ok).contents, RestoreMode.REPLACE)
        assertThat(sameHost.credentials.removedScopes).isEmpty()
    }

    @Test
    fun `invalid files are rejected`() = runTest {
        val env = Env(this)
        assertThat(env.manager.parse("{}")).isEqualTo(BackupParseResult.Invalid(BackupError.NOT_A_BACKUP))
        assertThat(env.manager.parse("<xml/>")).isEqualTo(BackupParseResult.Invalid(BackupError.UNREADABLE))
    }
}
