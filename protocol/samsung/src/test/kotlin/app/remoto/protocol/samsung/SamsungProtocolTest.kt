package app.remoto.protocol.samsung

import app.remoto.core.model.KeyAction
import app.remoto.core.model.KnownApp
import app.remoto.core.model.PowerState
import app.remoto.core.model.RemoteKey
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Test

class SamsungProtocolTest {

    @Test
    fun `every RemoteKey is mapped, handled specially or explicitly unsupported`() {
        val special = SamsungKeyCodes.powerKeys + RemoteKey.PLAY_PAUSE
        for (key in RemoteKey.entries) {
            val handled = key in SamsungKeyCodes.codes || key in special || key in SamsungKeyCodes.unsupported
            assertWithMessage(key.name).that(handled).isTrue()
        }
        assertThat(SamsungKeyCodes.codes.keys.intersect(special + SamsungKeyCodes.unsupported)).isEmpty()
        SamsungKeyCodes.codes.values.forEach { assertThat(it).matches("KEY_[A-Z0-9_]+") }
    }

    @Test
    fun `key mapping uses the standard Samsung codes`() {
        val expected = mapOf(
            RemoteKey.UP to "KEY_UP", RemoteKey.DOWN to "KEY_DOWN", RemoteKey.LEFT to "KEY_LEFT",
            RemoteKey.RIGHT to "KEY_RIGHT", RemoteKey.OK to "KEY_ENTER", RemoteKey.BACK to "KEY_RETURN",
            RemoteKey.HOME to "KEY_HOME", RemoteKey.SETTINGS to "KEY_MENU", RemoteKey.MENU to "KEY_TOOLS",
            RemoteKey.PLAY to "KEY_PLAY", RemoteKey.PAUSE to "KEY_PAUSE", RemoteKey.STOP to "KEY_STOP",
            RemoteKey.FAST_FORWARD to "KEY_FF", RemoteKey.REWIND to "KEY_REWIND",
            RemoteKey.VOLUME_UP to "KEY_VOLUP", RemoteKey.VOLUME_DOWN to "KEY_VOLDOWN", RemoteKey.MUTE to "KEY_MUTE",
            RemoteKey.CHANNEL_UP to "KEY_CHUP", RemoteKey.CHANNEL_DOWN to "KEY_CHDOWN",
            RemoteKey.INPUT to "KEY_SOURCE", RemoteKey.INFO to "KEY_INFO", RemoteKey.GUIDE to "KEY_GUIDE",
            RemoteKey.CAPTIONS to "KEY_CAPTION", RemoteKey.RED to "KEY_RED", RemoteKey.GREEN to "KEY_GREEN",
            RemoteKey.YELLOW to "KEY_YELLOW", RemoteKey.BLUE to "KEY_CYAN",
        )
        expected.forEach { (key, code) -> assertWithMessage(key.name).that(SamsungKeyCodes.codes[key]).isEqualTo(code) }
        (0..9).forEach { assertThat(SamsungKeyCodes.codes[RemoteKey.valueOf("DIGIT_$it")]).isEqualTo("KEY_$it") }
    }

    @Test
    fun `key message has the exact Samsung shape`() {
        val json = Json.parseToJsonElement(SamsungMessages.key("KEY_HOME", KeyAction.PRESS)).jsonObject
        assertThat(json["method"]!!.jsonPrimitive.content).isEqualTo("ms.remote.control")
        val params = json["params"]!!.jsonObject
        assertThat(params.mapValues { it.value.jsonPrimitive.content }).containsExactly(
            "Cmd", "Click", "DataOfCmd", "KEY_HOME", "Option", "false", "TypeOfRemote", "SendRemoteKey",
        )
        assertThat(SamsungMessages.keyCommand(KeyAction.DOWN)).isEqualTo("Press")
        assertThat(SamsungMessages.keyCommand(KeyAction.UP)).isEqualTo("Release")
    }

    @Test
    fun `launch message targets the host with the action type`() {
        val json = Json.parseToJsonElement(SamsungMessages.launchApp("111299001912", "DEEP_LINK")).jsonObject
        assertThat(json["method"]!!.jsonPrimitive.content).isEqualTo("ms.channel.emit")
        val params = json["params"]!!.jsonObject
        assertThat(params["event"]!!.jsonPrimitive.content).isEqualTo("ed.apps.launch")
        assertThat(params["to"]!!.jsonPrimitive.content).isEqualTo("host")
        assertThat(params["data"]!!.jsonObject["appId"]!!.jsonPrimitive.content).isEqualTo("111299001912")
        assertThat(params["data"]!!.jsonObject["action_type"]!!.jsonPrimitive.content).isEqualTo("DEEP_LINK")
    }

    @Test
    fun `device info parses power state, model, MAC and token support`() {
        val on = SamsungDeviceInfo.parse(
            """{"device":{"PowerState":"on","wifiMac":"a0-d0-5b-11-22-33","modelName":"UE50TU7090","name":"TV","TokenAuthSupport":"true"},"name":"TV"}""",
        )
        assertThat(on).isEqualTo(SamsungDeviceInfo("TV", "UE50TU7090", "A0:D0:5B:11:22:33", PowerState.ON, true))

        val standby = SamsungDeviceInfo.parse("""{"device":{"PowerState":"standby","TokenAuthSupport":"false"}}""")
        assertThat(standby.powerState).isEqualTo(PowerState.STANDBY)
        assertThat(standby.tokenAuthSupport).isFalse()
        assertThat(standby.macAddress).isNull()

        // Pre-2018 models omit PowerState and only answer while on.
        val legacy = SamsungDeviceInfo.parse("""{"device":{"modelName":"UE40KU6000"},"name":"[TV] Legacy"}""")
        assertThat(legacy.powerState).isEqualTo(PowerState.ON)
        assertThat(legacy.name).isEqualTo("[TV] Legacy")
        assertThat(legacy.tokenAuthSupport).isNull()

        assertThat(SamsungDeviceInfo.parse("""{"device":{"PowerState":"weird"}}""").powerState).isEqualTo(PowerState.UNKNOWN)
    }

    @Test
    fun `MAC normalization rejects garbage`() {
        assertThat(normalizeMac("fc:f1:52:01:02:03")).isEqualTo("FC:F1:52:01:02:03")
        assertThat(normalizeMac("00:00:00:00:00:00")).isNull()
        assertThat(normalizeMac("not a mac")).isNull()
        assertThat(normalizeMac(null)).isNull()
    }

    @Test
    fun `token is read from ms channel connect`() {
        val (event, data) = SamsungMessages.parseEvent("""{"event":"ms.channel.connect","data":{"id":"x","token":"12345"}}""")!!
        assertThat(event).isEqualTo(SamsungMessages.EVENT_CONNECT)
        assertThat(SamsungMessages.token(data)).isEqualTo("12345")
        assertThat(SamsungMessages.token(null)).isNull()
        assertThat(SamsungMessages.parseEvent("not json")).isNull()
    }

    @Test
    fun `every known app has ids or a name to match`() {
        KnownApp.entries.forEach { app ->
            assertWithMessage(app.name)
                .that(SamsungApps.idsFor(app).isNotEmpty() || SamsungApps.names[app].orEmpty().isNotEmpty()).isTrue()
        }
        val installed = listOf(InstalledApp("x1", "Prime Video", 2), InstalledApp("x2", "Disney+", 2))
        assertThat(SamsungApps.findInstalled(KnownApp.PRIME_VIDEO, installed)?.appId).isEqualTo("x1")
        assertThat(SamsungApps.findInstalled(KnownApp.DISNEY_PLUS, installed)?.appId).isEqualTo("x2")
        assertThat(SamsungApps.findInstalled(KnownApp.SPOTIFY, installed)).isNull()
    }
}
