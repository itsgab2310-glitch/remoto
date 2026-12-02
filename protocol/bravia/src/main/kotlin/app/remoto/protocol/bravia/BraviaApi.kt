package app.remoto.protocol.bravia

import app.remoto.core.model.TvError
import app.remoto.core.model.TvException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import okhttp3.Credentials
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.io.InterruptedIOException
import java.util.concurrent.atomic.AtomicInteger

/** How requests prove they are authorized. */
internal sealed interface BraviaAuth {
    data object None : BraviaAuth
    data class PreSharedKey(val key: String) : BraviaAuth {
        override fun toString() = "PreSharedKey(***)" // never in logs or crash reports
    }
    data class Cookie(val value: String) : BraviaAuth {
        override fun toString() = "Cookie(***)"
    }
}

/** Outcome of a JSON-RPC call that reached the TV and was not rejected for authorization reasons. */
internal sealed interface RpcResult {
    data class Success(val result: JsonArray) : RpcResult
    data class Error(val code: Int, val message: String) : RpcResult
}

/** Raw HTTP answer, used where the caller must inspect the status (actRegister). */
internal class RawResponse(val code: Int, val body: String, val setCookies: List<String>) {
    /** Value of the `auth` cookie the TV hands out after PIN registration, if any. */
    val authCookie: String?
        get() = setCookies.firstNotNullOfOrNull { header ->
            header.split(';').first().trim().takeIf { it.startsWith("$AUTH_COOKIE=") }
                ?.substringAfter('=')?.takeIf { it.isNotEmpty() }
        }
}

internal const val AUTH_COOKIE = "auth"

/**
 * Transport for Sony's Scalar Web API (JSON-RPC over HTTP, `/sony/<service>`) and IRCC (SOAP, `/sony/ircc`).
 * Blocking OkHttp calls run on [ioDispatcher]; all failures surface as [TvException].
 */
internal class BraviaApi(
    private val client: OkHttpClient,
    host: String,
    port: Int,
    private val ioDispatcher: CoroutineDispatcher,
) {
    /** Credentials attached to every request (except actRegister, which manages its own). */
    @Volatile
    var auth: BraviaAuth = BraviaAuth.None

    private val baseUrl: HttpUrl? = runCatching {
        HttpUrl.Builder().scheme("http").host(host).port(port).addPathSegment("sony").build()
    }.getOrNull()

    private val ids = AtomicInteger(1)

    /** Performs a call and returns the TV's JSON-RPC error as a value; HTTP 401/403 throws PairingRequired. */
    suspend fun rpcOrError(
        service: String,
        method: String,
        params: List<JsonElement> = emptyList(),
        version: String = "1.0",
    ): RpcResult = post(service, method, params, version, basicPin = null, useAuth = true).toRpcResult(method)

    /** Performs a call and returns its `result` array; any error throws [TvException]. */
    suspend fun rpc(
        service: String,
        method: String,
        params: List<JsonElement> = emptyList(),
        version: String = "1.0",
    ): JsonArray = when (val r = rpcOrError(service, method, params, version)) {
        is RpcResult.Success -> r.result
        is RpcResult.Error -> throw r.toException(method)
    }

    /**
     * `accessControl.actRegister`. Without [pin] the TV shows a PIN and answers 401;
     * with the right PIN (HTTP Basic, empty user) it answers 200 and sets the `auth` cookie.
     */
    suspend fun register(clientId: String, nickname: String, pin: String?): RawResponse {
        val params = listOf(
            buildJsonObject {
                put("clientid", clientId)
                put("nickname", nickname)
                put("level", "private")
            },
            JsonArray(listOf(buildJsonObject { put("value", "yes"); put("function", "WOL") })),
        )
        return post("accessControl", "actRegister", params, "1.0", basicPin = pin, useAuth = false)
    }

    /** Sends one IRCC code (`X_SendIRCC`). */
    suspend fun sendIrcc(code: String) {
        val url = requireUrl().newBuilder().addPathSegment("ircc").build()
        val request = Request.Builder()
            .url(url)
            .header("SOAPACTION", "\"$IRCC_SOAP_ACTION\"")
            .applyAuth()
            .post(irccEnvelope(code).toRequestBody(XML))
            .build()
        val response = execute(request)
        when {
            response.code == 401 || response.code == 403 -> throw pairingRequired()
            response.code !in 200..299 -> throw TvException(TvError.Protocol("IRCC rejected (HTTP ${response.code})"))
        }
    }

    private suspend fun post(
        service: String,
        method: String,
        params: List<JsonElement>,
        version: String,
        basicPin: String?,
        useAuth: Boolean,
    ): RawResponse {
        val body = buildJsonObject {
            put("method", method)
            put("id", ids.getAndIncrement())
            put("params", JsonArray(params))
            put("version", version)
        }.toString()
        val builder = Request.Builder()
            .url(requireUrl().newBuilder().addPathSegment(service).build())
            .post(body.toRequestBody(JSON))
        if (useAuth) builder.applyAuth()
        if (basicPin != null) builder.header("Authorization", Credentials.basic("", basicPin))
        return execute(builder.build())
    }

    private fun Request.Builder.applyAuth(): Request.Builder = when (val a = auth) {
        BraviaAuth.None -> this
        is BraviaAuth.PreSharedKey -> header("X-Auth-PSK", a.key)
        is BraviaAuth.Cookie -> header("Cookie", "$AUTH_COOKIE=${a.value}")
    }

    private fun requireUrl(): HttpUrl =
        baseUrl ?: throw TvException(TvError.Unreachable, "Invalid TV address")

    private suspend fun execute(request: Request): RawResponse = withContext(ioDispatcher) {
        try {
            client.newCall(request).execute().use { r ->
                RawResponse(r.code, r.body?.stringCapped().orEmpty(), r.headers("Set-Cookie"))
            }
        } catch (e: InterruptedIOException) {
            throw TvException(TvError.Timeout, "Sony TV did not answer in time", e)
        } catch (e: IOException) {
            throw TvException(TvError.Unreachable, e.message, e)
        }
    }

    private fun RawResponse.toRpcResult(method: String): RpcResult {
        if (code == 401 || code == 403) throw pairingRequired()
        val json = try {
            Json.parseToJsonElement(body).jsonObject
        } catch (e: SerializationException) {
            throw protocolError(method, code, e)
        } catch (e: IllegalArgumentException) {
            throw protocolError(method, code, e)
        }
        json["error"]?.let { error ->
            val array = runCatching { error.jsonArray }.getOrNull()
            val errorCode = (array?.getOrNull(0) as? JsonPrimitive)?.intOrNull
                ?: throw TvException(TvError.Protocol("$method: malformed error $error"))
            val message = array.getOrNull(1)?.let { (it as? JsonPrimitive)?.content }.orEmpty()
            return RpcResult.Error(errorCode, message)
        }
        if (code !in 200..299) throw protocolError(method, code, null)
        val result = json["result"] as? JsonArray
            ?: throw TvException(TvError.Protocol("$method: response without result"))
        return RpcResult.Success(result)
    }

    private fun protocolError(method: String, code: Int, cause: Throwable?) =
        TvException(TvError.Protocol("$method: unexpected response (HTTP $code)"), cause = cause)

    companion object {
        private val JSON = "application/json; charset=UTF-8".toMediaType()
        private val XML = "text/xml; charset=UTF-8".toMediaType()
        const val IRCC_SOAP_ACTION = "urn:schemas-sony-com:service:IRCC:1#X_SendIRCC"

        fun irccEnvelope(code: String): String =
            """<?xml version="1.0"?>""" +
                """<s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" """ +
                """s:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/">""" +
                """<s:Body><u:X_SendIRCC xmlns:u="urn:schemas-sony-com:service:IRCC:1">""" +
                "<IRCCCode>$code</IRCCCode>" +
                "</u:X_SendIRCC></s:Body></s:Envelope>"
    }
}

/** JSON-RPC error codes Sony uses for "not authorized". */
private val AUTH_ERROR_CODES = setOf(401, 403)

internal val RpcResult.Error.isAuthError: Boolean get() = code in AUTH_ERROR_CODES

internal fun RpcResult.Error.toException(method: String): TvException =
    if (isAuthError) pairingRequired() else TvException(TvError.Protocol("$method failed: [$code] $message"))

internal fun pairingRequired() = TvException(TvError.PairingRequired, "Sony TV refused authorization")

/** First object of a result like `[{...}]`, or of a nested list like `[[{...}, ...]]`. */
internal fun JsonArray.objects(): List<JsonObject> {
    val first = firstOrNull() ?: return emptyList()
    return when (first) {
        is JsonArray -> first.mapNotNull { it as? JsonObject }
        is JsonObject -> mapNotNull { it as? JsonObject }
        else -> emptyList()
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
