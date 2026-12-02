package app.remoto.protocol.roku

import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.IOException

class ResponseCapTest {

    @Test
    fun `body within the cap is read whole`() {
        assertEquals("<apps/>", "<apps/>".toResponseBody().stringCapped(max = 7))
    }

    @Test
    fun `oversized body from a hostile device fails instead of filling memory`() {
        val body = "x".repeat(10_000).toResponseBody()
        assertThrows(IOException::class.java) { body.stringCapped(max = 9_999) }
    }
}
