package app.remoto.protocol.lg

import app.remoto.core.model.KnownApp
import app.remoto.core.model.PowerState
import app.remoto.core.model.RemoteKey
import app.remoto.core.model.VolumeState
import com.google.common.truth.Truth.assertThat
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Test

class LgPayloadsTest {

    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

    @Test
    fun `volume - webOS 4 and webOS 5+ shapes, partial updates, external speaker`() {
        assertThat(LgPayloads.volume(json("""{"returnValue":true,"volume":9,"muted":false,"volumeMax":100}"""), null))
            .isEqualTo(VolumeState(9, 100, false))
        assertThat(LgPayloads.volume(json("""{"volumeStatus":{"volume":15,"muteStatus":true,"maxVolume":100}}"""), null))
            .isEqualTo(VolumeState(15, 100, true))
        val previous = VolumeState(15, 100, true)
        assertThat(LgPayloads.volume(json("""{"changed":["muted"],"muted":false}"""), previous)).isEqualTo(VolumeState(15, 100, false))
        assertThat(LgPayloads.volume(json("""{"volume":-1,"muted":false}"""), null)).isNull()
        assertThat(LgPayloads.volume(json("""{"volume":150,"volumeMax":100}"""), null)).isEqualTo(VolumeState(100, 100, false))
    }

    @Test
    fun `power states`() {
        fun state(text: String) = LgPayloads.powerState(json(text))
        assertThat(state("""{"state":"Active"}""")).isEqualTo(PowerState.ON)
        assertThat(state("""{"state":"Screen Off"}""")).isEqualTo(PowerState.ON)
        assertThat(state("""{"state":"Screen Saver"}""")).isEqualTo(PowerState.ON)
        assertThat(state("""{"state":"Active Standby"}""")).isEqualTo(PowerState.STANDBY)
        assertThat(state("""{"state":"Suspend"}""")).isEqualTo(PowerState.STANDBY)
        assertThat(state("""{"state":"Power Off"}""")).isEqualTo(PowerState.STANDBY)
        assertThat(state("""{"state":"Active","processing":"Request Active Standby"}""")).isEqualTo(PowerState.STANDBY)
        assertThat(state("""{"state":"Active","processing":"Prepare Suspend"}""")).isEqualTo(PowerState.STANDBY)
        assertThat(state("""{"state":"Active","processing":"Screen On"}""")).isEqualTo(PowerState.ON)
        assertThat(state("""{}""")).isEqualTo(PowerState.UNKNOWN)
    }

    @Test
    fun `MAC parsing and normalization`() {
        assertThat(LgPayloads.normalizeMac("a8:23:fe:01:02:03")).isEqualTo("A8:23:FE:01:02:03")
        assertThat(LgPayloads.normalizeMac("A823FE010203")).isEqualTo("A8:23:FE:01:02:03")
        assertThat(LgPayloads.normalizeMac("a8-23-fe-01-02-03")).isEqualTo("A8:23:FE:01:02:03")
        assertThat(LgPayloads.normalizeMac("00:00:00:00:00:00")).isNull()
        assertThat(LgPayloads.normalizeMac("nope")).isNull()
        val info = json("""{"wiredInfo":{"macAddress":"a8:23:fe:01:02:03"},"wifiInfo":{"macAddress":"a8:23:fe:0a:0b:0c"}}""")
        assertThat(LgPayloads.connectionMacs(info, null)).containsExactly("A8:23:FE:01:02:03", "A8:23:FE:0A:0B:0C").inOrder()
        assertThat(LgPayloads.connectionMacs(info, "wifi").first()).isEqualTo("A8:23:FE:0A:0B:0C")
        assertThat(LgPayloads.connectedInterface(json("""{"wired":{"state":"connected"},"wifi":{"state":"disconnected"}}"""))).isEqualTo("wired")
        assertThat(LgPayloads.findMac(json("""{"a":[{"b":{"macAddress":"a8:23:fe:01:02:03"}}]}"""))).isEqualTo("A8:23:FE:01:02:03")
    }

    @Test
    fun `launch point matching`() {
        val points = listOf(
            LgLaunchPoint("youtube.leanback.kids", "YouTube Kids"),
            LgLaunchPoint("youtube.leanback.v5", "YouTube"),
            LgLaunchPoint("com.disney.app", "Disney+"),
            LgLaunchPoint("amazon.v2", "Amazon Prime Video"),
            LgLaunchPoint("it.rai.raiplay", "Rai Play"),
            LgLaunchPoint("netflix", "N"),
        )
        assertThat(LgApps.find(KnownApp.YOUTUBE, points)?.id).isEqualTo("youtube.leanback.v5")
        assertThat(LgApps.find(KnownApp.DISNEY_PLUS, points)?.id).isEqualTo("com.disney.app")
        assertThat(LgApps.find(KnownApp.PRIME_VIDEO, points)?.id).isEqualTo("amazon.v2")
        assertThat(LgApps.find(KnownApp.RAIPLAY, points)?.id).isEqualTo("it.rai.raiplay")
        assertThat(LgApps.find(KnownApp.NETFLIX, points)?.id).isEqualTo("netflix") // by known id
        assertThat(LgApps.find(KnownApp.SPOTIFY, points)).isNull()
        assertThat(KnownApp.entries.filter { it != KnownApp.RAIPLAY }.all { LgApps.appIds(it).isNotEmpty() }).isTrue()
    }

    @Test
    fun `every key has a command and buttons use valid webOS names`() {
        val buttons = setOf(
            "UP", "DOWN", "LEFT", "RIGHT", "ENTER", "BACK", "HOME", "MENU", "QMENU", "EXIT", "INFO", "GUIDE", "CC",
            "INPUT_HUB", "FASTFORWARD", "REWIND", "MUTE", "RED", "GREEN", "YELLOW", "BLUE",
        ) + (0..9).map { it.toString() }
        for (key in RemoteKey.entries) {
            val command = LgKeys.command(key)
            if (command is LgCommand.Button) assertThat(buttons).contains(command.name)
            if (command is LgCommand.Request) assertThat(command.uri).startsWith("ssap://")
        }
        assertThat(PointerSocket.buttonFrame("UP")).isEqualTo("type:button\nname:UP\n\n")
    }

    @Test
    fun `register payload`() {
        val withKey = LgManifest.registerPayload("abc")
        assertThat(withKey["client-key"].toString()).isEqualTo("\"abc\"")
        assertThat(LgManifest.registerPayload(null).containsKey("client-key")).isFalse()
        assertThat(LgManifest.permissions).contains("CONTROL_POWER")
    }
}
