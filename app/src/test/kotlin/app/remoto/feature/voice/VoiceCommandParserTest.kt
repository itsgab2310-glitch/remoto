package app.remoto.feature.voice

import app.remoto.core.model.KnownApp
import app.remoto.core.model.RemoteKey
import app.remoto.feature.voice.VoiceCommand.Channel
import app.remoto.feature.voice.VoiceCommand.Key
import app.remoto.feature.voice.VoiceCommand.LaunchApp
import app.remoto.feature.voice.VoiceCommand.PowerOff
import app.remoto.feature.voice.VoiceCommand.PowerOn
import app.remoto.feature.voice.VoiceCommand.RunMacro
import app.remoto.feature.voice.VoiceCommand.Search
import app.remoto.feature.voice.VoiceCommand.SetVolume
import app.remoto.feature.voice.VoiceCommand.Unknown
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import org.junit.Test

class VoiceCommandParserTest {

    private val macros = listOf("Serata film", "Buonanotte", "Movie night")

    private fun parse(text: String) = VoiceCommandParser.parse(text, macros)

    private fun assertAll(expected: VoiceCommand, vararg phrases: String) {
        phrases.forEach { assertWithMessage(it).that(parse(it)).isEqualTo(expected) }
    }

    @Test
    fun `apps in italian and english`() {
        assertAll(LaunchApp(KnownApp.YOUTUBE), "apri YouTube", "Apri you tube", "metti youtube", "open YouTube", "launch youtube", "YouTube", "avvia YouTube", "apri l'app di YouTube")
        assertAll(LaunchApp(KnownApp.NETFLIX), "apri Netflix", "lancia netflix", "start Netflix", "Netflix per favore", "open the Netflix app")
        assertAll(LaunchApp(KnownApp.DISNEY_PLUS), "apri Disney+", "open disney plus", "apri disney")
        assertAll(LaunchApp(KnownApp.PRIME_VIDEO), "apri Prime Video", "open amazon prime")
        assertAll(LaunchApp(KnownApp.RAIPLAY), "metti RaiPlay", "apri rai play")
        assertAll(LaunchApp(KnownApp.SPOTIFY), "apri Spotify")
    }

    @Test
    fun `relative volume`() {
        val up = Key(RemoteKey.VOLUME_UP, VoiceCommandParser.DEFAULT_VOLUME_STEPS)
        val down = Key(RemoteKey.VOLUME_DOWN, VoiceCommandParser.DEFAULT_VOLUME_STEPS)
        assertAll(up, "volume su", "alza il volume", "Alza volume", "aumenta il volume", "più forte", "volume up", "turn the volume up", "turn up the volume", "louder")
        assertAll(down, "volume giù", "abbassa il volume", "diminuisci il volume", "meno forte", "volume down", "turn the volume down", "quieter")
        assertAll(Key(RemoteKey.VOLUME_UP, 5), "alza il volume di 5", "alza il volume di cinque")
        assertAll(Key(RemoteKey.VOLUME_DOWN, 20), "abbassa il volume di 50")
    }

    @Test
    fun `absolute volume`() {
        assertAll(SetVolume(20), "volume 20", "volume venti", "metti il volume a 20", "set volume to 20", "volume twenty", "alza il volume a 20")
        assertAll(SetVolume(23), "volume ventitré", "volume twenty three")
        assertAll(SetVolume(38), "volume trentotto")
        assertAll(SetVolume(100), "volume 150")
    }

    @Test
    fun mute() {
        assertAll(Key(RemoteKey.MUTE), "muto", "Mute", "togli l'audio", "metti muto", "spegni l'audio", "unmute", "silenzio")
    }

    @Test
    fun power() {
        assertAll(PowerOn, "accendi la tv", "Accendi", "accendi la televisione", "turn on the tv", "turn on", "power on", "switch on the TV")
        assertAll(PowerOff, "spegni la tv", "spegni", "turn off the TV", "power off", "switch off")
    }

    @Test
    fun channels() {
        assertAll(Channel("5"), "canale 5", "canale cinque", "metti il canale 5", "channel 5", "channel five")
        assertAll(Channel("105"), "canale 105", "channel 105")
        assertAll(Key(RemoteKey.CHANNEL_UP), "canale su", "canale successivo", "prossimo canale", "channel up", "next channel")
        assertAll(Key(RemoteKey.CHANNEL_DOWN), "canale giù", "canale precedente", "channel down", "previous channel")
    }

    @Test
    fun `playback and navigation`() {
        assertAll(Key(RemoteKey.PAUSE), "pausa", "metti in pausa", "pause", "stop")
        assertAll(Key(RemoteKey.PLAY), "play", "riproduci", "riprendi", "resume", "continua")
        assertAll(Key(RemoteKey.BACK), "indietro", "torna indietro", "back", "go back")
        assertAll(Key(RemoteKey.HOME), "home", "casa", "schermata principale", "go home", "vai alla home")
        assertAll(Key(RemoteKey.OK), "ok", "conferma", "select")
        assertAll(Key(RemoteKey.LEFT), "sinistra", "left")
    }

    @Test
    fun search() {
        assertAll(Search("Stranger Things"), "cerca Stranger Things", "Cerca Stranger Things", "search Stranger Things", "search for Stranger Things", "find Stranger Things")
        assertAll(Search("gattini"), "cerca su youtube gattini")
        assertAll(Key(RemoteKey.SEARCH), "cerca")
    }

    @Test
    fun scenes() {
        assertAll(RunMacro("Serata film"), "avvia serata film", "Avvia la scena Serata Film", "scena serata film", "esegui serata film", "serata film")
        assertAll(RunMacro("Buonanotte"), "buonanotte", "avvia buonanotte")
        assertAll(RunMacro("Movie night"), "start movie night", "run the scene movie night", "movie night")
        assertThat(parse("avvia la scena cena")).isEqualTo(RunMacro("cena"))
        assertThat(VoiceCommandParser.parse("avvia festa")).isEqualTo(RunMacro("festa"))
    }

    @Test
    fun `a scene named like an app wins over the app`() {
        assertThat(VoiceCommandParser.parse("netflix", listOf("Netflix"))).isEqualTo(RunMacro("Netflix"))
        assertThat(VoiceCommandParser.parse("apri netflix", listOf("Netflix"))).isEqualTo(LaunchApp(KnownApp.NETFLIX))
    }

    @Test
    fun `unknown phrases are reported verbatim`() {
        assertThat(parse("fammi un caffè")).isEqualTo(Unknown("fammi un caffè"))
        assertThat(parse("   ")).isEqualTo(Unknown(""))
        assertThat(parse("what's the weather")).isEqualTo(Unknown("what's the weather"))
    }

    @Test
    fun `number words`() {
        assertThat(VoiceCommandParser.trailingNumber("canale ventuno")).isEqualTo(21)
        assertThat(VoiceCommandParser.trailingNumber("volume ventotto")).isEqualTo(28)
        assertThat(VoiceCommandParser.trailingNumber("volume cento")).isEqualTo(100)
        assertThat(VoiceCommandParser.trailingNumber("volume forty two")).isEqualTo(42)
        assertThat(VoiceCommandParser.trailingNumber("nessun numero")).isNull()
    }
}
