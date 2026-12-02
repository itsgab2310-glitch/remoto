package app.remoto.core.data

import app.remoto.core.data.json.RemotoJson
import app.remoto.core.data.json.toDto
import app.remoto.core.data.json.toMacro
import app.remoto.core.model.Favorite
import app.remoto.core.model.KnownApp
import app.remoto.core.model.Macro
import app.remoto.core.model.MacroStep
import app.remoto.core.model.RemoteKey
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class MacroJsonTest {

    private val allSteps = listOf(
        MacroStep.PowerOn,
        MacroStep.Wait(4_000),
        MacroStep.LaunchApp(KnownApp.NETFLIX),
        MacroStep.SetVolume(20),
        MacroStep.Key(RemoteKey.DIGIT_1),
        MacroStep.Key(RemoteKey.VOLUME_UP, repeat = 3),
        MacroStep.Text("Stranger Things"),
        MacroStep.PowerOff,
    )

    @Test
    fun `steps round trip`() {
        val json = RemotoJson.encodeSteps(allSteps)
        assertThat(RemotoJson.decodeSteps(json)).isEqualTo(allSteps)
    }

    @Test
    fun `wire format is stable and tagged`() {
        val json = RemotoJson.encodeSteps(listOf(MacroStep.PowerOn, MacroStep.LaunchApp(KnownApp.YOUTUBE), MacroStep.Key(RemoteKey.OK)))
        assertThat(json).contains("\"type\":\"power_on\"")
        assertThat(json).contains("\"app\":\"youtube\"")
        assertThat(json).contains("\"key\":\"OK\"")
    }

    @Test
    fun `unknown or invalid steps are skipped, not fatal`() {
        val json = """[{"type":"power_on"},{"type":"teleport"},{"type":"key","key":"WARP_DRIVE"},
            {"type":"app","app":"unknown_app"},{"type":"volume","level":500},{"type":"wait","ms":1000,"extra":true}]"""
        assertThat(RemotoJson.decodeSteps(json)).containsExactly(MacroStep.PowerOn, MacroStep.Wait(1_000)).inOrder()
    }

    @Test
    fun `malformed json gives no steps`() {
        assertThat(RemotoJson.decodeSteps("not json")).isEmpty()
        assertThat(RemotoJson.decodeSteps("{\"type\":\"power_on\"}")).isEmpty()
    }

    @Test
    fun `macro dto round trip`() {
        val macro = Macro("m1", "Serata film", "movie", "tv-1", allSteps)
        assertThat(macro.toDto().toMacro()).isEqualTo(macro)
    }

    @Test
    fun `favorites round trip`() {
        val favorites = listOf(
            Favorite.App("a", KnownApp.RAIPLAY),
            Favorite.Channel("c", "Rai 1", "1", sendOk = true),
            Favorite.Channel("d", "TG24", "50", sendOk = false),
        )
        assertThat(RemotoJson.decodeFavorites(RemotoJson.encodeFavorites(favorites))).isEqualTo(favorites)
    }

    @Test
    fun `invalid favorites are dropped`() {
        val json = """[{"type":"channel","id":"x","name":"Bad","number":"12a"},{"type":"app","id":"y","app":"nope"},
            {"type":"app","id":"z","app":"netflix"},{"type":"app","id":"z","app":"youtube"}]"""
        assertThat(RemotoJson.decodeFavorites(json)).containsExactly(Favorite.App("z", KnownApp.NETFLIX))
    }

    @Test
    fun `channel favorite sends digits then OK`() {
        assertThat(Favorite.Channel("c", "Canale 5", "105").keys())
            .containsExactly(RemoteKey.DIGIT_1, RemoteKey.DIGIT_0, RemoteKey.DIGIT_5, RemoteKey.OK).inOrder()
        assertThat(Favorite.Channel("c", "Canale 5", "5", sendOk = false).keys()).containsExactly(RemoteKey.DIGIT_5)
    }
}
