package app.remoto.core.data

import app.remoto.core.data.backup.BackupCodec
import app.remoto.core.data.backup.BackupError
import app.remoto.core.data.backup.BackupKind
import app.remoto.core.data.backup.BackupParseResult
import app.remoto.core.data.settings.AppSettings
import app.remoto.core.data.settings.ThemeSkin
import app.remoto.core.model.Favorite
import app.remoto.core.model.KnownApp
import app.remoto.core.model.Macro
import app.remoto.core.model.MacroStep
import app.remoto.core.model.TvBrand
import app.remoto.core.model.TvDevice
import app.remoto.core.model.TvProtocol
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class BackupCodecTest {

    private val tv = TvDevice(
        id = "tv-1", name = "Soggiorno", host = "192.168.1.40", protocol = TvProtocol.ANDROID_TV_REMOTE_V2,
        brand = TvBrand.SONY, port = 6466, macAddress = "AA:BB:CC:DD:EE:FF", model = "XR-55", iconKey = "living_room",
        secondaryProtocols = listOf(TvProtocol.SONY_BRAVIA), lastConnectedAt = 123L,
    )
    private val tv2 = TvDevice(id = "tv-2", name = "Camera", host = "192.168.1.41", protocol = TvProtocol.FIRE_TV, brand = TvBrand.AMAZON)
    private val settings = AppSettings(hapticIntensity = 30, leftHandedMode = true, themeSkin = ThemeSkin.NEON, accentColor = 0xFF5DD3B6)
    private val macro = Macro("m1", "Serata film", "movie", "tv-1", listOf(MacroStep.PowerOn, MacroStep.Wait(3000), MacroStep.LaunchApp(KnownApp.NETFLIX)))
    private val favorite = Favorite.Channel("f1", "Rai 1", "1")

    private fun full() = BackupCodec.encode(BackupKind.FULL, 1_700_000_000_000, listOf(tv, tv2), settings, listOf(macro), listOf(favorite))

    private fun ok(text: String) = (BackupCodec.decode(text) as BackupParseResult.Ok).contents

    @Test
    fun `full backup round trip`() {
        val contents = ok(full())
        assertThat(contents.kind).isEqualTo(BackupKind.FULL)
        assertThat(contents.exportedAt).isEqualTo(1_700_000_000_000)
        assertThat(contents.tvs).containsExactly(tv.copy(lastConnectedAt = null), tv2).inOrder()
        assertThat(contents.settings).isEqualTo(settings)
        assertThat(contents.macros).containsExactly(macro)
        assertThat(contents.favorites).containsExactly(favorite)
        assertThat(contents.skipped).isEqualTo(0)
    }

    @Test
    fun `has format and version`() {
        val text = full()
        assertThat(text).contains("\"format\": \"remoto-backup\"")
        assertThat(text).contains("\"version\": 1")
    }

    @Test
    fun `never contains credentials or pairing state`() {
        val text = full().lowercase()
        listOf("token", "psk", "secret", "password", "certificate", "private", "credential", "adbkey", "selecteddevice", "onboarding")
            .forEach { assertThat(text).doesNotContain(it) }
    }

    @Test
    fun `scenes export holds only macros`() {
        val text = BackupCodec.encode(BackupKind.SCENES, 1L, listOf(tv), settings, listOf(macro), listOf(favorite))
        assertThat(text).doesNotContain("192.168.1.40")
        val contents = ok(text)
        assertThat(contents.kind).isEqualTo(BackupKind.SCENES)
        assertThat(contents.macros).containsExactly(macro)
        assertThat(contents.tvs).isEmpty()
        assertThat(contents.settings).isNull()
        assertThat(contents.favorites).isEmpty()
    }

    @Test
    fun `rejects garbage, foreign json, newer versions and empty files`() {
        assertThat(BackupCodec.decode("hello")).isEqualTo(BackupParseResult.Invalid(BackupError.UNREADABLE))
        assertThat(BackupCodec.decode("[1,2]")).isEqualTo(BackupParseResult.Invalid(BackupError.UNREADABLE))
        assertThat(BackupCodec.decode("""{"name":"x"}""")).isEqualTo(BackupParseResult.Invalid(BackupError.NOT_A_BACKUP))
        assertThat(BackupCodec.decode("""{"format":"remoto-backup","version":99,"tvs":[]}"""))
            .isEqualTo(BackupParseResult.Invalid(BackupError.NEWER_VERSION))
        assertThat(BackupCodec.decode("""{"format":"remoto-backup","version":1}"""))
            .isEqualTo(BackupParseResult.Invalid(BackupError.EMPTY))
        assertThat(BackupCodec.decode(" ".repeat(BackupCodec.MAX_BYTES + 1)))
            .isEqualTo(BackupParseResult.Invalid(BackupError.TOO_LARGE))
    }

    @Test
    fun `invalid items are skipped and counted`() {
        val text = """
            {"format":"remoto-backup","version":1,"kind":"full","exportedAt":1,
             "tvs":[{"id":"a","name":"Ok","host":"10.0.0.2","protocol":"ROKU_ECP"},
                    {"id":"b","name":"Bad proto","host":"10.0.0.3","protocol":"BETAMAX"},
                    {"id":"c","name":"Bad host","host":"http://evil/x y","protocol":"ROKU_ECP"},
                    {"id":"d","name":"Bad port","host":"10.0.0.4","protocol":"ROKU_ECP","port":70000}],
             "macros":[{"id":"m","name":"","steps":[]},{"id":"n","name":"Ok","steps":[{"type":"power_off"},{"type":"nope"}]}],
             "favorites":[{"type":"app","id":"x","app":"netflix"},{"type":"channel","id":"y","number":"abc"}],
             "unknownField":{"future":true}}
        """.trimIndent()
        val contents = ok(text)
        assertThat(contents.tvs.map { it.id }).containsExactly("a")
        assertThat(contents.macros).containsExactly(Macro("n", "Ok", steps = listOf(MacroStep.PowerOff)))
        assertThat(contents.favorites).containsExactly(Favorite.App("x", KnownApp.NETFLIX))
        assertThat(contents.skipped).isEqualTo(5)
    }
}
