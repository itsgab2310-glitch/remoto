package app.remoto.feature.homedetect

import app.remoto.core.model.TvDevice
import app.remoto.core.model.TvProtocol
import app.remoto.testing.FakeTvRepository
import app.remoto.testing.homeTvDetector
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.Test

class HomeTvSelectorTest {

    private fun tv(id: String, last: Long? = null, protocol: TvProtocol = TvProtocol.ANDROID_TV_REMOTE_V2, port: Int? = null) =
        TvDevice(id = id, name = id, host = "192.168.1.$id".takeIf { id.all(Char::isDigit) } ?: "10.0.0.1", protocol = protocol, port = port, lastConnectedAt = last)

    private val living = tv("1", last = 300)
    private val bedroom = tv("2", last = 200)
    private val office = tv("3", last = 100)
    private val saved = listOf(living, bedroom, office)

    @Test
    fun `stays when the selected TV answers`() {
        assertThat(HomeTvSelector.choose("1", saved, setOf("1", "2"), "home", emptyMap())).isNull()
    }

    @Test
    fun `stays when nothing else answers`() {
        assertThat(HomeTvSelector.choose("1", saved, emptySet(), "home", emptyMap())).isNull()
    }

    @Test
    fun `switches to the reachable TV`() {
        assertThat(HomeTvSelector.choose("1", saved, setOf("3"), "home", emptyMap())).isEqualTo(office)
    }

    @Test
    fun `prefers TVs seen on the current network, then the most recent`() {
        val seen = mapOf("2" to "office-net", "3" to "home")
        assertThat(HomeTvSelector.choose("1", saved, setOf("2", "3"), "home", seen)).isEqualTo(office)
        assertThat(HomeTvSelector.choose("1", saved, setOf("2", "3"), "elsewhere", emptyMap())).isEqualTo(bedroom)
        // Never seen beats seen on another network.
        assertThat(HomeTvSelector.choose("1", saved, setOf("2", "3"), "home", mapOf("2" to "office-net"))).isEqualTo(office)
    }

    @Test
    fun `probe order puts the selected TV first and caps the list`() {
        val many = (1..12).map { tv("$it", last = it.toLong()) }
        val order = HomeTvSelector.probeOrder("5", many, "home", mapOf("2" to "home"))
        assertThat(order.first().id).isEqualTo("5")
        assertThat(order[1].id).isEqualTo("2")
        assertThat(order).hasSize(HomeTvSelector.MAX_PROBES)
    }

    @Test
    fun `probe ports follow the protocol`() {
        assertThat(HomeTvSelector.probePort(tv("1"))).isEqualTo(6466)
        assertThat(HomeTvSelector.probePort(tv("1", protocol = TvProtocol.SONY_BRAVIA))).isEqualTo(80)
        assertThat(HomeTvSelector.probePort(tv("1", protocol = TvProtocol.FIRE_TV))).isEqualTo(5555)
        assertThat(HomeTvSelector.probePort(tv("1", protocol = TvProtocol.ROKU_ECP))).isEqualTo(8060)
        assertThat(HomeTvSelector.probePort(tv("1", protocol = TvProtocol.SKY_Q))).isEqualTo(49160)
        assertThat(HomeTvSelector.probePort(tv("1", port = 1234))).isEqualTo(1234)
    }

    @Test
    fun `fingerprint depends on subnet and gateway only`() {
        val a = HomeTvSelector.fingerprint("192.168.1.37", 24, "192.168.1.1")
        assertThat(HomeTvSelector.fingerprint("192.168.1.80", 24, "192.168.1.1")).isEqualTo(a)
        assertThat(HomeTvSelector.fingerprint("192.168.1.80", 24, "192.168.1.254")).isNotEqualTo(a)
        assertThat(HomeTvSelector.fingerprint("192.168.2.80", 24, "192.168.1.1")).isNotEqualTo(a)
        assertThat(HomeTvSelector.fingerprint("fe80::1", 64, null)).isNull()
        assertThat(a).doesNotContain("192")
    }

    @Test
    fun `detector checks once per network and remembers TVs`() = runTest {
        val repo = FakeTvRepository(saved)
        val detector = homeTvDetector(repo, reachable = setOf("2"))
        assertThat(detector.shouldCheck()).isTrue()
        assertThat(detector.shouldCheck()).isFalse()
        assertThat(detector.findBetterTv("1")).isEqualTo(bedroom)
        assertThat(homeTvDetector(repo, reachable = setOf("1", "2")).findBetterTv("1")).isNull()
        assertThat(homeTvDetector(FakeTvRepository(listOf(living)), reachable = emptySet()).findBetterTv("1")).isNull()
    }
}
