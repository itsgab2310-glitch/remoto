package app.remoto.protocol.roku

import app.remoto.core.model.TvError
import app.remoto.core.model.TvException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.io.InterruptedIOException

/** TvError detail used when the Roku refuses ECP commands ("Control by mobile apps" = Limited / Disabled). */
const val ECP_LIMITED = "ecp_limited"

/**
 * Transport for the Roku External Control Protocol (plain HTTP on port 8060, no auth).
 * Blocking OkHttp calls run on [ioDispatcher]; all failures surface as [TvException].
 */
internal class RokuApi(
    private val client: OkHttpClient,
    host: String,
    port: Int,
    private val ioDispatcher: CoroutineDispatcher,
) {
    private val baseUrl: HttpUrl? = runCatching {
        HttpUrl.Builder().scheme("http").host(host).port(port).build()
    }.getOrNull()

    suspend fun deviceInfo(): RokuDeviceInfo = RokuXml.parseDeviceInfo(get("query", "device-info"))

    suspend fun apps(): List<RokuApp> = RokuXml.parseApps(get("query", "apps"))

    /** `POST /<verb>/<key>` where verb is keypress / keydown / keyup; [encodedKey] is already path-encoded. */
    suspend fun key(verb: String, encodedKey: String) {
        val url = requireUrl().newBuilder().addPathSegment(verb).addEncodedPathSegment(encodedKey).build()
        post(url)
    }

    suspend fun launch(appId: String, contentId: String? = null, mediaType: String? = null) {
        val url = requireUrl().newBuilder().addPathSegment("launch").addPathSegment(appId).apply {
            if (contentId != null) addQueryParameter("contentId", contentId)
            if (mediaType != null) addQueryParameter("mediaType", mediaType)
        }.build()
        post(url)
    }

    private suspend fun get(vararg segments: String): String {
        val url = requireUrl().newBuilder().apply { segments.forEach { addPathSegment(it) } }.build()
        return execute(Request.Builder().url(url).get().build())
    }

    private suspend fun post(url: HttpUrl) {
        execute(Request.Builder().url(url).post(ByteArray(0).toRequestBody(null)).build())
    }

    private fun requireUrl(): HttpUrl = baseUrl ?: throw TvException(TvError.Unreachable, "Invalid Roku address")

    private suspend fun execute(request: Request): String = withContext(ioDispatcher) {
        val (code, body) = try {
            client.newCall(request).execute().use { r -> r.code to r.body?.stringCapped().orEmpty() }
        } catch (e: InterruptedIOException) {
            throw TvException(TvError.Timeout, "Roku did not answer in time", e)
        } catch (e: IOException) {
            throw TvException(TvError.Unreachable, e.message, e)
        }
        when {
            code in 200..299 -> body
            code == 401 || code == 403 ->
                throw TvException(TvError.Protocol(ECP_LIMITED), "Roku refused ECP (HTTP $code): ${body.take(200)}")
            else -> throw TvException(TvError.Protocol("Roku ${request.url.encodedPath} failed (HTTP $code)"))
        }
    }
}


/** The body as text, failing with an [java.io.IOException] beyond [max] bytes (a hostile LAN device could stream forever). */
internal fun okhttp3.ResponseBody.stringCapped(max: Long = MAX_RESPONSE_BYTES): String {
    val source = source()
    if (source.request(max + 1)) throw java.io.IOException("Response larger than $max bytes")
    return source.buffer.readString(contentType()?.charset(Charsets.UTF_8) ?: Charsets.UTF_8)
}

/** Real answers are a few KB (a Roku app list maybe a hundred). */
internal const val MAX_RESPONSE_BYTES: Long = 2L * 1024 * 1024
