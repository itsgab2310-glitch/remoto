package app.remoto.protocol.bravia

import app.remoto.core.model.ConnectionState
import app.remoto.core.model.CredentialStore
import app.remoto.core.model.KeyAction
import app.remoto.core.model.KnownApp
import app.remoto.core.model.PairingMethod
import app.remoto.core.model.PowerState
import app.remoto.core.model.RemoteKey
import app.remoto.core.model.TvCapability
import app.remoto.core.model.TvController
import app.remoto.core.model.TvDevice
import app.remoto.core.model.TvError
import app.remoto.core.model.TvException
import app.remoto.core.model.VolumeState
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import java.util.UUID
import kotlin.time.Duration

/**
 * Model/MAC data reported by `system.getSystemInformation`.
 * [macAddress] is normalized to `AA:BB:CC:DD:EE:FF` (or `null` when the TV does not report one).
 */
data class BraviaSystemInfo(val model: String?, val name: String?, val macAddress: String?)

/**
 * [TvController] for Sony Bravia TVs over the Scalar Web API (JSON-RPC, `/sony/<service>`) plus IRCC.
 *
 * **Authentication.** Two modes, both persisted in [CredentialStore] under scope `bravia:<deviceId>`:
 * - *PIN pairing* ([PairingMethod.CODE_ON_TV]): [startPairing] calls `accessControl.actRegister`, the TV shows
 *   a 4-digit PIN; [finishPinPairing] repeats the call with HTTP Basic auth and stores the returned `auth` cookie.
 *   When the cookie later expires the controller silently re-registers with the stored PIN once before
 *   reporting [TvError.PairingRequired].
 * - *Pre-Shared Key* ([PairingMethod.PRE_SHARED_KEY]): [usePreSharedKey] verifies and stores the key, sent as
 *   `X-Auth-PSK` afterwards.
 *
 * [finishPairing] picks between them: a 4-digit numeric code entered while a PIN is pending is tried as the PIN
 * first (then as a PSK), anything else is treated as a PSK.
 *
 * **Keys.** Sent via IRCC, codes from `getRemoteControllerInfo` (cached) with a built-in fallback table.
 * IRCC has no press-and-hold: [KeyAction.DOWN] sends a single press, [KeyAction.UP] is ignored.
 * Power keys prefer `setPowerStatus` and fall back to IRCC.
 *
 * **State.** While connected, power and volume are polled every `pollInterval` (power first; volume only when ON).
 * Polling stops on [disconnect], on lost authorization, or after [MAX_POLL_FAILURES] consecutive network failures.
 */
class BraviaController internal constructor(
    override val device: TvDevice,
    private val credentialStore: CredentialStore,
    httpClient: OkHttpClient,
    ioDispatcher: CoroutineDispatcher,
    private val pollInterval: Duration,
) : TvController {

    override val capabilities: Set<TvCapability> = setOf(
        TvCapability.KEYS,
        TvCapability.TEXT_INPUT,
        TvCapability.APP_LAUNCH,
        TvCapability.VOLUME_SET,
        TvCapability.VOLUME_STATE,
        TvCapability.POWER_STATE,
        TvCapability.POWER_ON_OVER_NETWORK,
    )

    private val _connectionState = MutableStateFlow<ConnectionState>(ConnectionState.Disconnected)
    override val connectionState: StateFlow<ConnectionState> = _connectionState.asStateFlow()

    private val _volume = MutableStateFlow<VolumeState?>(null)
    override val volume: StateFlow<VolumeState?> = _volume.asStateFlow()

    private val _powerState = MutableStateFlow(PowerState.UNKNOWN)
    override val powerState: StateFlow<PowerState> = _powerState.asStateFlow()

    private val api = BraviaApi(httpClient, device.host, device.port ?: DEFAULT_PORT, ioDispatcher)
    private val scope = CoroutineScope(SupervisorJob() + ioDispatcher)
    private val credentialScope = "bravia:${device.id}"
    private val credentialsMutex = Mutex()

    @Volatile private var credentialsLoaded = false
    @Volatile private var clientId: String? = null
    @Volatile private var storedPin: String? = null
    @Volatile private var pinPending = false
    @Volatile private var pollJob: Job? = null
    @Volatile private var irccCodes: Map<String, String>? = null
    @Volatile private var apps: List<BraviaApp>? = null
    @Volatile private var systemInfo: BraviaSystemInfo? = null
    @Volatile private var pauseNext = true

    override suspend fun connect() {
        _connectionState.value = ConnectionState.Connecting
        try {
            loadCredentials()
            authorized { systemInfo = readSystemInformation() }
            pinPending = false
            _connectionState.value = ConnectionState.Connected
            startPolling()
        } catch (e: TvException) {
            _connectionState.value = when (e.error) {
                TvError.PairingRequired -> ConnectionState.PairingRequired(preferredMethod())
                else -> ConnectionState.Failed(e.error)
            }
            throw e
        }
    }

    /**
     * Asks the TV to show a PIN. Returns [PairingMethod.CODE_ON_TV] when it does,
     * [PairingMethod.PRE_SHARED_KEY] when the TV refuses PIN registration (PSK-only authentication),
     * or [PairingMethod.NONE] when the TV registered us without a PIN (the controller is then connected).
     */
    override suspend fun startPairing(): PairingMethod {
        loadCredentials()
        val response = api.register(ensureClientId(), NICKNAME, pin = null)
        val cookie = response.authCookie
        return when {
            response.code == 401 -> {
                pinPending = true
                _connectionState.value = ConnectionState.PairingRequired(PairingMethod.CODE_ON_TV)
                PairingMethod.CODE_ON_TV
            }
            response.code in 200..299 && cookie != null -> {
                saveCookie(cookie, pin = null)
                connect()
                PairingMethod.NONE
            }
            else -> {
                pinPending = false
                _connectionState.value = ConnectionState.PairingRequired(PairingMethod.PRE_SHARED_KEY)
                PairingMethod.PRE_SHARED_KEY
            }
        }
    }

    /**
     * Completes pairing. A 4-digit numeric [code] typed while a PIN is pending (after [startPairing] returned
     * [PairingMethod.CODE_ON_TV]) is the PIN, retried as a PSK if the TV rejects it; any other code is a PSK.
     * Throws [TvError.PairingRejected] if neither works.
     */
    override suspend fun finishPairing(code: String) {
        val trimmed = code.trim()
        if (pinPending && PIN_REGEX.matches(trimmed)) {
            if (tryPin(trimmed) || tryPreSharedKey(trimmed)) return connect()
            _connectionState.value = ConnectionState.PairingRequired(PairingMethod.CODE_ON_TV)
            throw TvException(TvError.PairingRejected, "Wrong PIN")
        }
        usePreSharedKey(trimmed)
    }

    /** Completes PIN pairing explicitly with the 4-digit [pin] shown on the TV. */
    suspend fun finishPinPairing(pin: String) {
        if (!tryPin(pin.trim())) {
            _connectionState.value = ConnectionState.PairingRequired(PairingMethod.CODE_ON_TV)
            throw TvException(TvError.PairingRejected, "Wrong PIN")
        }
        connect()
    }

    /**
     * Uses the Pre-Shared Key configured on the TV (Settings → Network → Home network → IP control).
     * Verifies it, stores it and connects; throws [TvError.PairingRejected] when the TV refuses it.
     */
    suspend fun usePreSharedKey(psk: String) {
        if (!tryPreSharedKey(psk.trim())) {
            _connectionState.value = ConnectionState.PairingRequired(PairingMethod.PRE_SHARED_KEY)
            throw TvException(TvError.PairingRejected, "Pre-Shared Key refused")
        }
        connect()
    }

    override suspend fun disconnect() {
        pollJob?.cancel()
        pollJob = null
        _connectionState.value = ConnectionState.Disconnected
    }

    override suspend fun sendKey(key: RemoteKey, action: KeyAction) {
        if (action == KeyAction.UP) return
        when (key) {
            RemoteKey.POWER_ON -> setPower(on = true)
            RemoteKey.POWER_OFF -> setPower(on = false)
            RemoteKey.POWER -> when (readPowerOrUnknown()) {
                PowerState.ON -> setPower(on = false)
                PowerState.STANDBY -> setPower(on = true)
                PowerState.UNKNOWN -> sendIrcc(key)
            }
            else -> sendIrcc(key)
        }
    }

    override suspend fun sendText(text: String) = authorized {
        val v11 = api.rpcOrError("appControl", "setTextForm", listOf(buildJsonObject { put("text", text) }), "1.1")
        if (v11 is RpcResult.Error) {
            if (v11.isAuthError) throw pairingRequired()
            api.rpc("appControl", "setTextForm", listOf(JsonPrimitive(text)), "1.0")
        }
    }

    override suspend fun launchApp(app: KnownApp) = authorized {
        val target = applications().findMatch(app)
            ?: applications(refresh = true).findMatch(app)
            ?: throw TvException(TvError.Protocol("${app.displayName} is not installed on the TV"))
        api.rpc("appControl", "setActiveApp", listOf(buildJsonObject { put("uri", target.uri) }))
        Unit
    }

    /** Sets the speaker volume, clamped to `[0, max]` (max from the last volume read, 100 if unknown). */
    override suspend fun setVolume(level: Int) = authorized {
        val current = _volume.value ?: runCatchingTv { readVolume() }
        val max = current?.max ?: DEFAULT_MAX_VOLUME
        val clamped = level.coerceIn(0, max)
        api.rpc(
            "audio",
            "setAudioVolume",
            listOf(buildJsonObject { put("target", SPEAKER); put("volume", clamped.toString()) }),
        )
        _volume.value = VolumeState(clamped, max, current?.muted ?: false)
    }

    /** MAC address for Wake-on-LAN: `getSystemInformation.macAddr`, else `getNetworkSettings.hwAddr`. */
    suspend fun fetchMacAddress(): String? = authorized {
        fetchSystemInformationInternal().macAddress ?: readNetworkMac()
    }

    /** Model, name and MAC as reported by the TV (cached after the first successful call). */
    suspend fun fetchSystemInformation(): BraviaSystemInfo = authorized { fetchSystemInformationInternal() }

    // ---- power -------------------------------------------------------------------------------

    private suspend fun setPower(on: Boolean) = authorized {
        try {
            api.rpc("system", "setPowerStatus", listOf(buildJsonObject { put("status", on) }))
        } catch (e: TvException) {
            if (e.error !is TvError.Protocol) throw e
            sendIrcc(if (on) RemoteKey.POWER_ON else RemoteKey.POWER_OFF)
        }
        _powerState.value = if (on) PowerState.ON else PowerState.STANDBY
    }

    private suspend fun readPower(): PowerState {
        val status = api.rpc("system", "getPowerStatus").objects().firstOrNull()?.string("status")
        return when (status) {
            "active" -> PowerState.ON
            "standby" -> PowerState.STANDBY
            else -> PowerState.UNKNOWN
        }.also { _powerState.value = it }
    }

    private suspend fun readPowerOrUnknown(): PowerState =
        runCatchingTv { readPower() } ?: PowerState.UNKNOWN

    // ---- volume ------------------------------------------------------------------------------

    private suspend fun readVolume(): VolumeState? {
        val entries = api.rpc("audio", "getVolumeInformation").objects()
        val speaker = entries.firstOrNull { it.string("target") == SPEAKER } ?: entries.firstOrNull()
            ?: return null
        val state = VolumeState(
            level = speaker.int("volume") ?: return null,
            max = speaker.int("maxVolume") ?: DEFAULT_MAX_VOLUME,
            muted = (speaker["mute"] as? JsonPrimitive)?.booleanOrNull ?: false,
        )
        _volume.value = state
        return state
    }

    // ---- keys --------------------------------------------------------------------------------

    private suspend fun sendIrcc(key: RemoteKey) = authorized {
        val names = IrccCodes.namesFor(key, pauseNext)
        if (key == RemoteKey.PLAY_PAUSE) pauseNext = !pauseNext
        val codes = remoteCodes()
        val code = names.firstNotNullOfOrNull { codes[it.lowercase()] ?: IrccCodes.fallback[it.lowercase()] }
            ?: throw TvException(TvError.Unsupported(TvCapability.KEYS), "No IRCC code for $key")
        api.sendIrcc(code)
    }

    /** IRCC codes advertised by the TV (lower-cased names); empty, and not cached, when the call fails. */
    private suspend fun remoteCodes(): Map<String, String> {
        irccCodes?.let { return it }
        val result = runCatchingTv { api.rpc("system", "getRemoteControllerInfo") } ?: return emptyMap()
        val list = result.firstOrNull { it is JsonArray } as? JsonArray ?: return emptyMap()
        return list.mapNotNull { it as? JsonObject }
            .mapNotNull { entry ->
                val name = entry.string("name") ?: return@mapNotNull null
                val value = entry.string("value") ?: return@mapNotNull null
                name.lowercase() to value
            }
            .toMap()
            .also { if (it.isNotEmpty()) irccCodes = it }
    }

    // ---- apps --------------------------------------------------------------------------------

    private suspend fun applications(refresh: Boolean = false): List<BraviaApp> {
        if (!refresh) apps?.let { return it }
        return api.rpc("appControl", "getApplicationList").objects()
            .mapNotNull { entry ->
                val uri = entry.string("uri") ?: return@mapNotNull null
                BraviaApp(entry.string("title").orEmpty(), uri)
            }
            .also { apps = it }
    }

    // ---- system info -------------------------------------------------------------------------

    private suspend fun fetchSystemInformationInternal(): BraviaSystemInfo =
        systemInfo ?: readSystemInformation().also { systemInfo = it }

    private suspend fun readSystemInformation(): BraviaSystemInfo {
        val info = api.rpc("system", "getSystemInformation").objects().firstOrNull()
            ?: throw TvException(TvError.Protocol("getSystemInformation: empty result"))
        return BraviaSystemInfo(
            model = info.string("model"),
            name = info.string("name"),
            macAddress = normalizeMac(info.string("macAddr")),
        )
    }

    private suspend fun readNetworkMac(): String? {
        val interfaces = runCatchingTv {
            api.rpc("system", "getNetworkSettings", listOf(buildJsonObject { put("netif", "") })).objects()
        } ?: return null
        val sameHost = interfaces.firstOrNull { it.string("ipAddrV4") == device.host }
        return (listOfNotNull(sameHost) + interfaces)
            .firstNotNullOfOrNull { normalizeMac(it.string("hwAddr")) }
    }

    // ---- polling -----------------------------------------------------------------------------

    private fun startPolling() {
        pollJob?.cancel()
        pollJob = scope.launch {
            var failures = 0
            while (isActive) {
                try {
                    authorized { if (readPower() == PowerState.ON) runCatchingTv { readVolume() } }
                    failures = 0
                } catch (e: TvException) {
                    when {
                        e.error == TvError.PairingRequired -> return@launch
                        ++failures >= MAX_POLL_FAILURES -> {
                            _connectionState.value = ConnectionState.Failed(e.error)
                            _powerState.value = PowerState.UNKNOWN
                            pollJob = null
                            return@launch
                        }
                    }
                }
                delay(pollInterval)
            }
        }
    }

    // ---- authentication ----------------------------------------------------------------------

    /**
     * Runs [block] with the stored credentials. On [TvError.PairingRequired] with a PIN-registered cookie,
     * re-registers silently with the stored PIN and retries once; otherwise moves to PairingRequired.
     */
    private suspend fun <T> authorized(block: suspend () -> T): T {
        loadCredentials()
        return try {
            block()
        } catch (e: TvException) {
            if (e.error != TvError.PairingRequired) throw e
            if (!renewCookie()) {
                onAuthorizationLost()
                throw e
            }
            try {
                block()
            } catch (retry: TvException) {
                if (retry.error == TvError.PairingRequired) onAuthorizationLost()
                throw retry
            }
        }
    }

    private fun onAuthorizationLost() {
        pollJob?.cancel()
        pollJob = null
        _connectionState.value = ConnectionState.PairingRequired(preferredMethod())
    }

    private suspend fun renewCookie(): Boolean {
        val pin = storedPin ?: return false
        val id = clientId ?: return false
        if (api.auth !is BraviaAuth.Cookie) return false
        val response = api.register(id, NICKNAME, pin)
        val cookie = response.authCookie.takeIf { response.code in 200..299 } ?: return false
        saveCookie(cookie, pin)
        return true
    }

    private suspend fun tryPin(pin: String): Boolean {
        loadCredentials()
        val response = api.register(ensureClientId(), NICKNAME, pin)
        val cookie = response.authCookie
        return when {
            response.code in 200..299 && cookie != null -> {
                saveCookie(cookie, pin)
                pinPending = false
                true
            }
            response.code == 401 || response.code == 403 -> false
            else -> throw TvException(TvError.Protocol("actRegister failed (HTTP ${response.code})"))
        }
    }

    private suspend fun tryPreSharedKey(psk: String): Boolean {
        if (psk.isEmpty()) return false
        loadCredentials()
        val previous = api.auth
        api.auth = BraviaAuth.PreSharedKey(psk)
        val info = try {
            readSystemInformation()
        } catch (e: TvException) {
            api.auth = previous
            if (e.error == TvError.PairingRequired) return false
            throw e
        }
        systemInfo = info
        put(KEY_PSK, psk)
        credentialStore.remove(credentialScope, KEY_COOKIE)
        credentialStore.remove(credentialScope, KEY_PIN)
        storedPin = null
        pinPending = false
        return true
    }

    private suspend fun saveCookie(cookie: String, pin: String?) {
        api.auth = BraviaAuth.Cookie(cookie)
        put(KEY_COOKIE, cookie)
        if (pin != null) put(KEY_PIN, pin) else credentialStore.remove(credentialScope, KEY_PIN)
        credentialStore.remove(credentialScope, KEY_PSK)
        storedPin = pin
    }

    private suspend fun ensureClientId(): String =
        clientId ?: "$NICKNAME:${UUID.randomUUID()}".also {
            put(KEY_CLIENT_ID, it)
            clientId = it
        }

    private suspend fun loadCredentials() {
        if (credentialsLoaded) return
        credentialsMutex.withLock {
            if (credentialsLoaded) return
            clientId = get(KEY_CLIENT_ID)
            storedPin = get(KEY_PIN)
            val psk = get(KEY_PSK)
            val cookie = get(KEY_COOKIE)
            api.auth = when {
                psk != null -> BraviaAuth.PreSharedKey(psk)
                cookie != null -> BraviaAuth.Cookie(cookie)
                else -> BraviaAuth.None
            }
            credentialsLoaded = true
        }
    }

    private fun preferredMethod(): PairingMethod =
        if (api.auth is BraviaAuth.PreSharedKey) PairingMethod.PRE_SHARED_KEY else PairingMethod.CODE_ON_TV

    private suspend fun get(key: String): String? = credentialStore.get(credentialScope, key)?.decodeToString()

    private suspend fun put(key: String, value: String) =
        credentialStore.put(credentialScope, key, value.encodeToByteArray())

    companion object {
        /** Default Scalar Web API / IRCC port. */
        const val DEFAULT_PORT = 80
        internal const val NICKNAME = "Remoto"
        internal const val KEY_CLIENT_ID = "clientId"
        internal const val KEY_PIN = "pin"
        internal const val KEY_COOKIE = "cookie"
        internal const val KEY_PSK = "psk"
        private const val SPEAKER = "speaker"
        private const val DEFAULT_MAX_VOLUME = 100
        private const val MAX_POLL_FAILURES = 3
        private val PIN_REGEX = Regex("\\d{4}")
    }
}

/** An entry of `appControl.getApplicationList`. */
internal data class BraviaApp(val title: String, val uri: String)

/**
 * Matches by Android package inside the Sony URI (e.g. `com.sony.dtv.com.netflix.ninja.…`), then by exact
 * title, then by title prefix — all case-insensitive, ignoring spaces and punctuation other than `+`.
 */
internal fun List<BraviaApp>.findMatch(app: KnownApp): BraviaApp? {
    fun norm(s: String) = s.lowercase().filter { it.isLetterOrDigit() || it == '+' }
    val wanted = norm(app.displayName)
    return firstOrNull { it.uri.contains(app.androidPackage, ignoreCase = true) }
        ?: firstOrNull { norm(it.title) == wanted }
        ?: firstOrNull { norm(it.title).startsWith(wanted) }
}

/** `fc-f1-52-01-02-03` / `FC:F1:52:01:02:03` → `FC:F1:52:01:02:03`; anything else → `null`. */
internal fun normalizeMac(raw: String?): String? {
    val hex = raw?.trim()?.replace('-', ':')?.uppercase() ?: return null
    return hex.takeIf { MAC_REGEX.matches(it) && it != "00:00:00:00:00:00" }
}

private val MAC_REGEX = Regex("([0-9A-F]{2}:){5}[0-9A-F]{2}")

private fun JsonObject.string(name: String): String? = (this[name] as? JsonPrimitive)?.contentOrNull

private fun JsonObject.int(name: String): Int? =
    (this[name] as? JsonPrimitive)?.let { it.intOrNull ?: it.contentOrNull?.toIntOrNull() }

/** Returns `null` for non-authorization [TvException]s; rethrows PairingRequired so callers can react. */
private suspend fun <T> runCatchingTv(block: suspend () -> T): T? = try {
    block()
} catch (e: TvException) {
    if (e.error == TvError.PairingRequired) throw e
    null
}
