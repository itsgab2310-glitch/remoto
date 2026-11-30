package app.remoto.protocol.bravia

import app.remoto.core.model.KnownApp
import app.remoto.core.model.RemoteKey
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class IrccCodesTest {

    @Test
    fun `fallback table matches well-known Bravia codes`() {
        assertThat(IrccCodes.fallback["confirm"]).isEqualTo("AAAAAQAAAAEAAABlAw==")
        assertThat(IrccCodes.fallback["num1"]).isEqualTo("AAAAAQAAAAEAAAAAAw==")
        assertThat(IrccCodes.fallback["num0"]).isEqualTo("AAAAAQAAAAEAAAAJAw==")
        assertThat(IrccCodes.fallback["poweroff"]).isEqualTo("AAAAAQAAAAEAAAAvAw==")
        assertThat(IrccCodes.fallback["return"]).isEqualTo("AAAAAgAAAJcAAAAjAw==")
        assertThat(IrccCodes.fallback["actionmenu"]).isEqualTo("AAAAAgAAAMQAAABLAw==")
        assertThat(IrccCodes.fallback["closedcaption"]).isEqualTo("AAAAAgAAAKQAAAAQAw==")
    }

    @Test
    fun `every key with an IRCC equivalent resolves through the fallback table`() {
        val unmapped = setOf(RemoteKey.DEL, RemoteKey.SEARCH, RemoteKey.ASSISTANT)
        for (key in RemoteKey.entries) {
            val names = IrccCodes.namesFor(key, pauseNext = true) + IrccCodes.namesFor(key, pauseNext = false)
            val resolved = names.any { IrccCodes.fallback.containsKey(it.lowercase()) }
            assertThat(resolved).isEqualTo(key !in unmapped)
        }
    }

    @Test
    fun `MAC normalization`() {
        assertThat(normalizeMac("fc-f1-52-01-02-0a")).isEqualTo("FC:F1:52:01:02:0A")
        assertThat(normalizeMac(" FC:F1:52:01:02:0A ")).isEqualTo("FC:F1:52:01:02:0A")
        assertThat(normalizeMac("")).isNull()
        assertThat(normalizeMac("00:00:00:00:00:00")).isNull()
        assertThat(normalizeMac(null)).isNull()
    }

    @Test
    fun `app matching prefers package, then exact title, then prefix`() {
        val apps = listOf(
            BraviaApp("Spotify - Music and Podcasts", "com.sony.dtv.spotify.Main"),
            BraviaApp("RaiPlay", "com.sony.dtv.it.rainet.androidtv.MainActivity"),
            BraviaApp("YouTube Kids", "com.sony.dtv.kids"),
            BraviaApp("YouTube", "com.sony.dtv.yt"),
        )
        assertThat(apps.findMatch(KnownApp.RAIPLAY)?.title).isEqualTo("RaiPlay")
        assertThat(apps.findMatch(KnownApp.YOUTUBE)?.uri).isEqualTo("com.sony.dtv.yt")
        assertThat(apps.findMatch(KnownApp.SPOTIFY)?.uri).isEqualTo("com.sony.dtv.spotify.Main")
        assertThat(apps.findMatch(KnownApp.NETFLIX)).isNull()
    }
}
