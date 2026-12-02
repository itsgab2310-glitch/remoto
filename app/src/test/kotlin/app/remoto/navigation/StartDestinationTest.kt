package app.remoto.navigation

import app.remoto.testing.tvDevice
import com.google.common.truth.Truth.assertThat
import org.junit.Test

class StartDestinationTest {

    private val a = tvDevice(id = "a")
    private val b = tvDevice(id = "b")

    @Test
    fun `selected saved TV opens its remote`() {
        assertThat(startDestination("b", listOf(a, b))).isEqualTo(Remote("b"))
    }

    @Test
    fun `unknown selection falls back to the most recent TV`() {
        assertThat(startDestination("gone", listOf(a, b))).isEqualTo(Remote("a"))
        assertThat(startDestination(null, listOf(a, b))).isEqualTo(Remote("a"))
    }

    @Test
    fun `no saved TV opens the brand picker`() {
        assertThat(startDestination("a", emptyList())).isEqualTo(BrandPicker)
    }
}
