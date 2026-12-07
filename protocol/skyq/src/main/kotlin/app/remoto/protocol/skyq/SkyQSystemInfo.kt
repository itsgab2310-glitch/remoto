package app.remoto.protocol.skyq

import app.remoto.core.model.PowerState
import app.remoto.core.model.TvError
import app.remoto.core.model.TvException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.io.InterruptedIOException

/**
 * Subset of the box's `GET http://<box>:9006/as/system/information` (and `/as/system/deviceinformation`) JSON.
 * Every field is optional: firmwares differ in what they report.
 */
data class SkyQSystemInfo(
    /** `true` while the box is in (active) standby. */
    val activeStandby: Boolean?,
    val deviceType: String?,
    val modelNumber: String?,
    val hardwareModel: String?,
    val hardwareName: String?,
    val manufacturer: String?,
    val serialNumber: String?,
    val ipAddress: String?,
    /** Raw `MACAddress` as reported (see [macAddress] for the canonical form). */
    val rawMacAddress: String?,
) {
    /** `activeStandby` true ⇒ STANDBY, false ⇒ ON, missing ⇒ UNKNOWN. */
    val powerState: PowerState
        get() = when (activeStandby) {
            true -> PowerState.STANDBY
            false -> PowerState.ON
            null -> PowerState.UNKNOWN
        }

    /** `AA:BB:CC:DD:EE:FF`, or `null` when missing or malformed. */
    val macAddress: String? get() = normalizeMac(rawMacAddress)

    companion object {
        private val json = Json { ignoreUnknownKeys = true; isLenient = true }

        /** Parses the JSON body; throws [TvException] with [TvError.Protocol] when it is not a JSON object. */
        fun parse(body: String): SkyQSystemInfo {
            val obj = try {
                json.parseToJsonElement(body) as? JsonObject
            } catch (e: SerializationException) {
                throw TvException(TvError.Protocol("Sky Q system information is not JSON"), cause = e)
            } catch (e: IllegalArgumentException) {
                throw TvException(TvError.Protocol("Sky Q system information is not JSON"), cause = e)
            } ?: throw TvException(TvError.Protocol("Sky Q system information is not a JSON object"))

            fun str(key: String): String? =
                (obj[key] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf(String::isNotEmpty)

            val standby = (obj["activeStandby"] as? JsonPrimitive)?.let { p ->
                p.booleanOrNull ?: p.contentOrNull?.trim()?.lowercase()?.let { it == "true" }
            }
            return SkyQSystemInfo(
                activeStandby = standby,
                deviceType = str("deviceType"),
                modelNumber = str("modelNumber"),
                hardwareModel = str("hardwareModel"),
                hardwareName = str("hardwareName"),
                manufacturer = str("manufacturer"),
                serialNumber = str("serialNumber"),
                ipAddress = str("IPAddress"),
                rawMacAddress = str("MACAddress") ?: str("macAddress"),
            )
        }

        /** Accepts `aa:bb:cc:dd:ee:ff`, `AA-BB-…` or `aabbccddeeff`; returns upper-case colon form or `null`. */
        fun normalizeMac(raw: String?): String? {
            val hex = raw?.filter { it.isLetterOrDigit() }?.uppercase() ?: return null
            if (hex.length != 12 || hex.any { it !in '0'..'9' && it !in 'A'..'F' }) return null
            if (hex == "000000000000") return null
            return hex.chunked(2).joinToString(":")
        }
    }
}

/** Plain-HTTP client for the box's local REST API on port 9006 (no auth). Failures surface as [TvException]. */
internal class SkyQRestApi(
    private val client: OkHttpClient,
    host: String,
    port: Int,
    private val ioDispatcher: CoroutineDispatcher,
) {
    private val baseUrl: HttpUrl? = runCatching {
        HttpUrl.Builder().scheme("http").host(host).port(port).addPathSegment("as").addPathSegment("system").build()
    }.getOrNull()

    suspend fun systemInformation(): SkyQSystemInfo = SkyQSystemInfo.parse(get("information"))

    suspend fun deviceInformation(): SkyQSystemInfo = SkyQSystemInfo.parse(get("deviceinformation"))

    private suspend fun get(segment: String): String = withContext(ioDispatcher) {
        val url = (baseUrl ?: throw TvException(TvError.Unreachable, "Invalid Sky Q address")).newBuilder()
            .addPathSegment(segment).build()
        val request = Request.Builder().url(url).get().build()
        val (code, body) = try {
            client.newCall(request).execute().use { r -> r.code to r.body?.stringCapped().orEmpty() }
        } catch (e: InterruptedIOException) {
            throw TvException(TvError.Timeout, "Sky Q did not answer in time", e)
        } catch (e: IOException) {
            throw TvException(TvError.Unreachable, e.message, e)
        }
        if (code !in 200..299) throw TvException(TvError.Protocol("Sky Q /as/system/$segment failed (HTTP $code)"))
        body
    }
}

/** The body as text, failing with an [IOException] beyond [max] bytes (a hostile LAN device could stream forever). */
internal fun okhttp3.ResponseBody.stringCapped(max: Long = MAX_RESPONSE_BYTES): String {
    val source = source()
    if (source.request(max + 1)) throw IOException("Response larger than $max bytes")
    return source.buffer.readString(contentType()?.charset(Charsets.UTF_8) ?: Charsets.UTF_8)
}

/** Real answers are well under 4 KB. */
internal const val MAX_RESPONSE_BYTES: Long = 256L * 1024
