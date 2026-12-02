package app.remoto.discovery.net

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL
import javax.inject.Inject

/** Status code and (truncated) body of an HTTP exchange. */
data class HttpResult(val code: Int, val body: String)

/** Minimal HTTP client for talking to TVs on the LAN. Returns `null` on any network failure. */
interface LocalHttpClient {
    suspend fun get(url: String, timeoutMs: Int): HttpResult?
    suspend fun post(url: String, body: String, contentType: String, timeoutMs: Int): HttpResult?
}

/** Checks whether a TCP port accepts connections. */
fun interface PortProber {
    suspend fun isOpen(host: String, port: Int, timeoutMs: Int): Boolean
}

/** [LocalHttpClient] on [HttpURLConnection] (no extra dependencies, no redirects, no caching). */
class UrlConnectionHttpClient @Inject constructor() : LocalHttpClient {

    override suspend fun get(url: String, timeoutMs: Int) = exchange(url, timeoutMs) { }

    override suspend fun post(url: String, body: String, contentType: String, timeoutMs: Int) =
        exchange(url, timeoutMs) {
            requestMethod = "POST"
            doOutput = true
            setRequestProperty("Content-Type", contentType)
            outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
        }

    private suspend fun exchange(url: String, timeoutMs: Int, configure: HttpURLConnection.() -> Unit): HttpResult? =
        withContext(Dispatchers.IO) {
            val connection = try {
                URL(url).openConnection() as? HttpURLConnection ?: return@withContext null // e.g. file:, ftp:
            } catch (_: IOException) {
                return@withContext null
            }
            try {
                connection.connectTimeout = timeoutMs
                connection.readTimeout = timeoutMs
                connection.instanceFollowRedirects = false
                connection.useCaches = false
                connection.configure()
                val code = connection.responseCode
                val stream = if (code in 200..299) connection.inputStream else connection.errorStream
                val text = stream?.use { input ->
                    val bytes = input.readNBytesCompat(MAX_BODY_BYTES)
                    bytes.toString(Charsets.UTF_8)
                }.orEmpty()
                HttpResult(code, text)
            } catch (_: IOException) {
                null
            } catch (_: SecurityException) {
                null // e.g. cleartext not permitted by the app's network security config
            } finally {
                connection.disconnect()
            }
        }

    private fun java.io.InputStream.readNBytesCompat(limit: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(8 * 1024)
        while (out.size() < limit) {
            val read = read(buffer, 0, minOf(buffer.size, limit - out.size()))
            if (read < 0) break
            out.write(buffer, 0, read)
        }
        return out.toByteArray()
    }

    private companion object {
        const val MAX_BODY_BYTES = 256 * 1024
    }
}

/** [PortProber] using a plain TCP connect. */
class SocketPortProber @Inject constructor() : PortProber {
    override suspend fun isOpen(host: String, port: Int, timeoutMs: Int): Boolean = withContext(Dispatchers.IO) {
        try {
            Socket().use { it.connect(InetSocketAddress(host, port), timeoutMs) }
            true
        } catch (_: IOException) {
            false
        }
    }
}
