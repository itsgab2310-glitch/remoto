package app.remoto.protocol.samsung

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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonElement
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** Timings and ports of [SamsungController]; tests shrink them. */
internal data class SamsungConfig(
    /** Port of the plain endpoints: REST `/api/v2/` and the legacy `ws://` channel. */
    val legacyPort: Int = SamsungController.LEGACY_PORT,
    /** How long [SamsungController.connect] waits for `ms.channel.connect` once the socket is open. */
    val authTimeout: Duration = 5.seconds,
    /** How long pairing waits for the user to press "Allow" on the TV. */
    val pairingTimeout: Duration = 45.seconds,
    /** How long [SamsungController.startPairing] waits after the prompt shows, in case the TV accepts at once. */
    val promptGrace: Duration = 300.milliseconds,
    /** Power-state polling of `/api/v2/` while connected. */
    val pollInterval: Duration = 10.seconds,
    /** Delay before re-reading the power state after a power key. */
    val powerRefreshDelay: Duration = 2.seconds,
    /** How long to wait for the TV's installed-app list. */
    val appListTimeout: Duration = 3.seconds,
    /** Clock for the `Time` field of mouse moves (epoch ms). */
    val clock: () -> Long = System::currentTimeMillis,
)

/**
 * [TvController] for Samsung Tizen smart TVs (2016+) over the `samsung.remote.control` WebSocket channel.
 *
 * **Transport.** `wss://<host>:8002` ([DEFAULT_PORT], or [TvDevice.port]) with a token on TVs that support it
 * (`TokenAuthSupport` in `/api/v2/`, 2018+), else `ws://<host>:8001` ([LEGACY_PORT]) without one. The TV's TLS
 * certificate is self-signed: it is pinned by SHA-256 on first pairing (trust on first use) and checked during every
 * later handshake, before the token is sent; a changed certificate ⇒ [TvError.PairingRequired].
 *
 * **Pairing** ([PairingMethod.ACCEPT_ON_TV]). Credentials live in [CredentialStore] scope `samsung:<deviceId>`
 * (transport, token, certificate fingerprint). [connect] fails fast with [TvError.PairingRequired] when the TV was
 * never paired, and also when the TV answers `ms.channel.unauthorized` (stale token / device denied) or keeps the
 * channel waiting (it is showing the "Allow" prompt again). [startPairing] opens the channel that makes the TV ask
 * "Allow / Deny" and returns [PairingMethod.ACCEPT_ON_TV] once it is showing (or [PairingMethod.NONE] when the TV
 * accepts immediately); the controller becomes [ConnectionState.Connected] by itself when the user accepts.
 * [finishPairing] ignores its code and waits (up to 45 s): denial, timeout or a closed channel ⇒
 * [TvError.PairingRejected]. The token the TV sends in `ms.channel.connect` is stored and reused.
 *
 * **Keys** are `ms.remote.control` / `SendRemoteKey` (see [SamsungKeyCodes]): [KeyAction.PRESS] ⇒ `Click`,
 * [KeyAction.DOWN] / [KeyAction.UP] ⇒ `Press` / `Release`. **Text** is `SendInputString` (base64), honoured while
 * the TV's keyboard is open ([keyboardActive]). **Apps** launch with `ed.apps.launch` using the TV's installed-app
 * list (`ed.installedApp.get`) and the [SamsungApps] id table; without the list, REST `POST /api/v2/applications/<id>`.
 *
 * **Power.** `GET http://<host>:8001/api/v2/` (no auth) gives power state, model and MAC ([fetchMacAddress],
 * for Wake-on-LAN, which the app handles — a TV in deep standby cannot be reached here). Polled every
 * `pollInterval` (10 s) while connected; 3 consecutive failures, or the socket dropping, ⇒
 * [ConnectionState.Failed] with [TvError.Unreachable]. No volume level over this API.
 */
class SamsungController internal constructor(
    override val device: TvDevice,
    private val credentialStore: CredentialStore,
    private val httpClient: OkHttpClient,
    private val ioDispatcher: CoroutineDispatcher,
    private val config: SamsungConfig,
) : TvController {

    override val capabilities: Set<TvCapability> = setOf(
        TvCapability.KEYS,
        TvCapability.TEXT_INPUT,
        TvCapability.APP_LAUNCH,
        TvCapability.POWER_STATE,
        TvCapability.POINTER,
    )

    private val _connectionState = MutableStateFlow<ConnectionState>(ConnectionState.Disconnected)
    override val connectionState: StateFlow<ConnectionState> = _connectionState.asStateFlow()

    override val volume: StateFlow<VolumeState?> = MutableStateFlow<VolumeState?>(null).asStateFlow()

    private val _powerState = MutableStateFlow(PowerState.UNKNOWN)
    override val powerState: StateFlow<PowerState> = _powerState.asStateFlow()

    private val _keyboardActive = MutableStateFlow(false)

    /** True while the TV's on-screen keyboard is open (`ms.remote.imeStart` … `ms.remote.imeEnd`). */
    val keyboardActive: StateFlow<Boolean> = _keyboardActive.asStateFlow()

    private val scope = CoroutineScope(SupervisorJob() + ioDispatcher)
    private val securePort = device.port ?: DEFAULT_PORT
    private val credentialScope = "samsung:${device.id}"

    /** Guards [session] and [pairing]. */
    private val lock = Mutex()
    @Volatile private var session: Session? = null
    private var pairing: Deferred<Session>? = null

    @Volatile private var deviceInfo: SamsungDeviceInfo? = null
    @Volatile private var pauseNext = false
    @Volatile private var lastPlayPauseCode = SamsungKeyCodes.PLAY

    override suspend fun connect() {
        lock.withLock {
            if (session != null) {
                _connectionState.value = ConnectionState.Connected
                return
            }
        }
        _connectionState.value = ConnectionState.Connecting
        try {
            val transport = Transport.fromStored(get(KEY_TRANSPORT))
                ?: throw TvException(TvError.PairingRequired, "Not paired with ${device.name}")
            refreshDeviceInfo()
            val token = get(KEY_TOKEN)
            val pinned = get(KEY_FINGERPRINT)
            val (socket, data) = try {
                open(transport, token, pinned, onOpened = null, config.authTimeout, TvError.PairingRequired)
            } catch (e: TvException) {
                // ms.channel.unauthorized / channel closed: the stored token is no longer accepted.
                if (e.error == TvError.PairingRejected) remove(KEY_TOKEN)
                throw e
            }
            saveCredentials(socket, data, keepToken = token)
            lock.withLock { install(socket) }
        } catch (e: TvException) {
            val error = if (e.error == TvError.PairingRejected) TvError.PairingRequired else e.error
            _connectionState.value = when (error) {
                TvError.PairingRequired -> ConnectionState.PairingRequired(PairingMethod.ACCEPT_ON_TV)
                else -> ConnectionState.Failed(error)
            }
            throw if (error == e.error) e else TvException(error, e.message, e)
        }
    }

    /**
     * Opens the channel that makes the TV show "Allow / Deny". Returns [PairingMethod.ACCEPT_ON_TV] once the prompt
     * is up; the connection completes in the background when the user accepts. Returns [PairingMethod.NONE] if the
     * TV accepted at once (the controller is then connected).
     */
    override suspend fun startPairing(): PairingMethod {
        val prompted = CompletableDeferred<Unit>()
        val attempt = lock.withLock {
            session?.let { return PairingMethod.NONE }
            pairing?.cancel()
            newPairingAttempt { prompted.complete(Unit) }.also { pairing = it }
        }
        _connectionState.value = ConnectionState.Connecting
        return try {
            select<Unit> {
                attempt.onAwait {}
                prompted.onAwait {}
            }
            withTimeoutOrNull(config.promptGrace) { attempt.await() }
            lock.withLock {
                if (session != null) PairingMethod.NONE else PairingMethod.ACCEPT_ON_TV.also { awaitingApproval() }
            }
        } catch (e: TvException) {
            lock.withLock { if (pairing === attempt) pairing = null }
            _connectionState.value = when (e.error) {
                TvError.PairingRejected -> ConnectionState.PairingRequired(PairingMethod.ACCEPT_ON_TV)
                else -> ConnectionState.Failed(e.error)
            }
            throw e
        } catch (e: CancellationException) {
            throw attemptCancelled(e)
        }
    }

    /**
     * Waits for the user to accept the prompt shown by [startPairing] (started now if needed); [code] is ignored.
     * Throws [TvError.PairingRejected] when the user denies it, it times out, or the TV closes the channel.
     */
    override suspend fun finishPairing(code: String) {
        val attempt = lock.withLock {
            if (session != null) return
            pairing ?: newPairingAttempt { awaitingApproval() }.also { pairing = it }
        }
        try {
            attempt.await()
        } catch (e: TvException) {
            val error = when (e.error) {
                TvError.PairingRequired, TvError.PairingRejected, TvError.Timeout -> TvError.PairingRejected
                else -> e.error
            }
            _connectionState.value = when (error) {
                TvError.PairingRejected -> ConnectionState.PairingRequired(PairingMethod.ACCEPT_ON_TV)
                else -> ConnectionState.Failed(error)
            }
            throw TvException(error, e.message, e)
        } catch (e: CancellationException) {
            throw attemptCancelled(e)
        } finally {
            lock.withLock { if (pairing === attempt) pairing = null }
        }
    }

    override suspend fun disconnect() {
        lock.withLock {
            pairing?.cancel()
            pairing = null
            session?.close()
            session = null
        }
        _keyboardActive.value = false
        _powerState.value = PowerState.UNKNOWN
        _connectionState.value = ConnectionState.Disconnected
    }

    /**
     * Sends [key]. [RemoteKey.POWER] toggles (`KEY_POWER`); [RemoteKey.POWER_ON] / [RemoteKey.POWER_OFF] send it only
     * when the known power state says it is needed (falling back to `KEY_POWERON` / `KEY_POWEROFF` when unknown).
     * Powering on a TV that is off needs Wake-on-LAN (see [fetchMacAddress]). [RemoteKey.DEL] is unsupported.
     */
    override suspend fun sendKey(key: RemoteKey, action: KeyAction) {
        if (key in SamsungKeyCodes.unsupported) {
            throw TvException(TvError.Unsupported(TvCapability.KEYS), "$key has no Samsung equivalent")
        }
        val active = activeSession()
        val code = when (key) {
            RemoteKey.POWER -> SamsungKeyCodes.POWER
            RemoteKey.POWER_ON, RemoteKey.POWER_OFF -> {
                if (action == KeyAction.UP) return
                val on = key == RemoteKey.POWER_ON
                when (_powerState.value) {
                    PowerState.ON -> if (on) return else SamsungKeyCodes.POWER
                    PowerState.STANDBY -> if (on) SamsungKeyCodes.POWER else return
                    PowerState.UNKNOWN -> if (on) SamsungKeyCodes.POWER_ON else SamsungKeyCodes.POWER_OFF
                }.let { return sendPower(active, it) }
            }
            RemoteKey.PLAY_PAUSE -> playPauseCode(action)
            else -> SamsungKeyCodes.codes[key]
                ?: throw TvException(TvError.Unsupported(TvCapability.KEYS), "No Samsung code for $key")
        }
        active.send(SamsungMessages.key(code, action))
        if (key == RemoteKey.POWER && action != KeyAction.UP) active.refreshPowerSoon()
    }

    /** Types [text] into the TV's open keyboard (`SendInputString`); ignored by the TV when no keyboard is open. */
    override suspend fun sendText(text: String) {
        if (text.isEmpty()) return
        activeSession().send(SamsungMessages.text(text))
    }

    /**
     * Moves the Tizen mouse cursor (`ProcessMouseDevice` / `Move`, relative). **Best-effort**: the message is the
     * one used by the open-source Samsung remotes, but not every model/firmware shows the cursor (the TV gives no
     * reply either way). Works in the Tizen web browser on the models that support a USB/BT mouse.
     */
    override suspend fun movePointer(dx: Int, dy: Int) {
        if (dx == 0 && dy == 0) return
        activeSession().send(SamsungMessages.mouseMove(dx, dy, config.clock()))
    }

    /** Left click (`ProcessMouseDevice` / `LeftClick`); best-effort like [movePointer]. */
    override suspend fun pointerClick() {
        activeSession().send(SamsungMessages.mouseLeftClick())
    }

    /**
     * Tizen's mouse channel has no wheel: scrolling is approximated with the channel keys, which page the Tizen
     * browser up / down (one key per call; horizontal scroll is ignored). Unverified on real hardware.
     */
    override suspend fun scroll(dx: Int, dy: Int) {
        if (dy == 0) return
        val code = if (dy > 0) "KEY_CHDOWN" else "KEY_CHUP"
        activeSession().send(SamsungMessages.key(code, KeyAction.PRESS))
    }

    /** Throws [TvError.Protocol] when the TV reports the app as not installed (or it cannot be launched here). */
    override suspend fun launchApp(app: KnownApp) {
        val active = activeSession()
        val installed = active.installedApps()
        if (installed != null) {
            val entry = SamsungApps.findInstalled(app, installed)
                ?: throw TvException(TvError.Protocol("${app.displayName} is not installed on the TV"))
            active.send(SamsungMessages.launchApp(entry.appId, entry.actionType))
            return
        }
        val ids = SamsungApps.idsFor(app)
        if (ids.isEmpty()) {
            throw TvException(TvError.Protocol("${app.displayName} cannot be launched on this TV"))
        }
        for (id in ids) if (restLaunch(id)) return
        active.send(SamsungMessages.launchApp(ids.first(), InstalledApp.ACTION_DEEP_LINK))
    }

    /** MAC address for Wake-on-LAN (`device.wifiMac` of `/api/v2/`); works without pairing while the TV answers. */
    suspend fun fetchMacAddress(): String? =
        deviceInfo?.macAddress ?: readDeviceInfo().also { deviceInfo = it }.macAddress

    /** Name, model, MAC and power state as reported now by `/api/v2/` (no pairing needed). */
    suspend fun fetchDeviceInfo(): SamsungDeviceInfo = readDeviceInfo().also {
        deviceInfo = it
        _powerState.value = it.powerState
    }

    // ---- keys ----------------------------------------------------------------------------------

    private fun sendPower(active: Session, code: String) {
        active.send(SamsungMessages.key(code, KeyAction.PRESS))
        active.refreshPowerSoon()
    }

    /** Tizen has no reliable play/pause toggle code: alternate PLAY and PAUSE, starting with PLAY. */
    private fun playPauseCode(action: KeyAction): String {
        if (action == KeyAction.UP) return lastPlayPauseCode
        val code = if (pauseNext) SamsungKeyCodes.PAUSE else SamsungKeyCodes.PLAY
        pauseNext = !pauseNext
        lastPlayPauseCode = code
        return code
    }

    // ---- REST ----------------------------------------------------------------------------------

    /** `http://<host>:8001/api/v2/` followed by [segments]. */
    private fun restUrl(vararg segments: String): HttpUrl = HttpUrl.Builder()
        .scheme("http")
        .host(device.host)
        .port(config.legacyPort)
        .addPathSegments(if (segments.isEmpty()) "api/v2/" else "api/v2")
        .apply { segments.forEach { addPathSegment(it) } }
        .build()

    private suspend fun readDeviceInfo(): SamsungDeviceInfo = withContext(ioDispatcher) {
        val request = Request.Builder().url(restUrl()).get().build()
        try {
            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    throw TvException(TvError.Protocol("/api/v2/ answered HTTP ${response.code}"))
                }
                SamsungDeviceInfo.parse(response.body?.stringCapped().orEmpty())
            }
        } catch (e: IOException) {
            throw TvException(e.toTvError(), "Cannot read ${device.host} device info", e)
        } catch (e: SerializationException) {
            throw TvException(TvError.Protocol("/api/v2/: ${e.message}"), cause = e)
        } catch (e: IllegalArgumentException) {
            throw TvException(TvError.Protocol("/api/v2/: ${e.message}"), cause = e)
        }
    }

    /** Best effort: updates [deviceInfo] and the power state; failures are ignored (the socket decides). */
    private suspend fun refreshDeviceInfo() {
        try {
            fetchDeviceInfo()
        } catch (e: TvException) {
            // Older models or a busy TV: the WebSocket is what matters.
        }
    }

    private suspend fun restLaunch(appId: String): Boolean = withContext(ioDispatcher) {
        val request = Request.Builder().url(restUrl("applications", appId)).post(ByteArray(0).toRequestBody()).build()
        try {
            httpClient.newCall(request).execute().use { it.isSuccessful }
        } catch (e: IOException) {
            false
        }
    }

    // ---- WebSocket -----------------------------------------------------------------------------

    private fun channelUrl(transport: Transport, token: String?): HttpUrl = HttpUrl.Builder()
        .scheme(if (transport == Transport.SECURE) "https" else "http")
        .host(device.host)
        .port(if (transport == Transport.SECURE) securePort else config.legacyPort)
        .addPathSegments("api/v2/channels/samsung.remote.control")
        .addQueryParameter("name", SamsungMessages.base64(CLIENT_NAME))
        .apply { if (token != null) addQueryParameter("token", token) }
        .build()

    /**
     * Opens the channel and waits up to [waitFor] for `ms.channel.connect`. If the socket opened but the TV did not
     * answer in time (it is showing the prompt), fails with [waitError]; if it did not even open, with Timeout.
     */
    private suspend fun open(
        transport: Transport,
        token: String?,
        pinned: String?,
        onOpened: (() -> Unit)?,
        waitFor: Duration,
        waitError: TvError,
    ): Pair<SamsungSocket, JsonElement?> {
        val trustManager = if (transport == Transport.SECURE) PinningTrustManager(pinned) else null
        val socket = SamsungSocket(transport, trustManager, onOpened)
        val client = if (trustManager == null) {
            httpClient
        } else {
            httpClient.newBuilder()
                .sslSocketFactory(trustManager.socketFactory(), trustManager)
                .hostnameVerifier { _, _ -> true } // self-signed, issued for no hostname; pinned instead
                .build()
        }
        socket.webSocket = client.newWebSocket(Request.Builder().url(channelUrl(transport, token)).build(), socket)
        try {
            val data = withTimeoutOrNull(waitFor) { socket.connected.await() }
            if (data == null && !socket.connected.isCompleted) {
                throw if (socket.wasOpened) {
                    TvException(waitError, "The TV did not accept the connection in time")
                } else {
                    TvException(TvError.Timeout, "No answer from ${device.host}")
                }
            }
            return socket to data
        } catch (e: Throwable) {
            socket.cancel()
            throw e
        }
    }

    private suspend fun saveCredentials(socket: SamsungSocket, data: JsonElement?, keepToken: String?) {
        put(KEY_TRANSPORT, socket.transport.stored)
        val token = SamsungMessages.token(data)
        when {
            token != null && token != keepToken -> put(KEY_TOKEN, token)
            token == null && keepToken == null -> remove(KEY_TOKEN)
        }
        val fingerprint = socket.fingerprint
        if (fingerprint != null) put(KEY_FINGERPRINT, fingerprint) else remove(KEY_FINGERPRINT)
    }

    /** Starts a prompting connection in the background; when it succeeds the controller connects. Call under [lock]. */
    private fun newPairingAttempt(onPrompt: () -> Unit): Deferred<Session> = scope.async {
        val info = try {
            fetchDeviceInfo()
        } catch (e: TvException) {
            null
        }
        val order = if (info?.tokenAuthSupport == false) {
            listOf(Transport.LEGACY, Transport.SECURE)
        } else {
            listOf(Transport.SECURE, Transport.LEGACY)
        }
        var result: Pair<SamsungSocket, JsonElement?>? = null
        var failure: TvException? = null
        for (transport in order) {
            try {
                result = open(transport, null, null, onPrompt, config.pairingTimeout, TvError.PairingRejected)
                break
            } catch (e: TvException) {
                failure = e
                // Port closed / not TLS: try the other endpoint. Anything else came from the TV itself.
                if (e.error != TvError.Unreachable && e.error !is TvError.Protocol) throw e
            }
        }
        val (socket, data) = result ?: throw failure!!
        try {
            lock.withLock {
                ensureActive() // cancelled by disconnect() or a newer attempt while the user was accepting
                if (pairing === coroutineContext.job) pairing = null
                saveCredentials(socket, data, keepToken = null)
                install(socket)
            }
        } catch (e: CancellationException) {
            socket.cancel()
            throw e
        }
    }

    /** The attempt was abandoned by [disconnect] or a newer [startPairing]; rethrows if the caller is cancelled. */
    private suspend fun attemptCancelled(cause: CancellationException): TvException {
        currentCoroutineContext().ensureActive()
        return TvException(TvError.PairingRejected, "Pairing attempt abandoned", cause)
    }

    private fun awaitingApproval() {
        _connectionState.value = ConnectionState.PairingRequired(PairingMethod.ACCEPT_ON_TV)
    }

    /** Replaces the current session with one over [socket]. Call under [lock]. */
    private fun install(socket: SamsungSocket): Session {
        session?.close()
        return Session(socket).also {
            session = it
            _connectionState.value = ConnectionState.Connected
            it.start()
        }
    }

    private suspend fun onConnectionLost(lost: Session) {
        lock.withLock {
            if (session !== lost) return
            session = null
            lost.close()
        }
        _keyboardActive.value = false
        _powerState.value = PowerState.UNKNOWN
        _connectionState.value = ConnectionState.Failed(TvError.Unreachable)
    }

    private fun activeSession(): Session = session ?: throw TvException(
        if (_connectionState.value is ConnectionState.PairingRequired) TvError.PairingRequired else TvError.Unreachable,
        "Not connected to ${device.name}",
    )

    // ---- session -------------------------------------------------------------------------------

    /** A connected channel with its power poller. */
    private inner class Session(private val socket: SamsungSocket) {
        private val job = SupervisorJob(scope.coroutineContext[Job])
        private val sessionScope = CoroutineScope(scope.coroutineContext + job)
        private val powerRefresh = Channel<Unit>(Channel.CONFLATED)
        @Volatile private var appsWaiter: CompletableDeferred<List<InstalledApp>>? = null
        @Volatile private var apps: List<InstalledApp>? = null

        fun start() {
            socket.onEvent = ::onEvent
            socket.setOnLost { scope.launch { onConnectionLost(this@Session) } }
            sessionScope.launch { pollPower() }
        }

        fun send(text: String) {
            if (!socket.send(text)) throw TvException(TvError.Unreachable, "Connection to ${device.name} lost")
        }

        fun refreshPowerSoon() {
            sessionScope.launch {
                delay(config.powerRefreshDelay)
                powerRefresh.trySend(Unit)
            }
        }

        /** The TV's installed apps, or `null` when it does not answer `ed.installedApp.get` in time. */
        suspend fun installedApps(): List<InstalledApp>? {
            apps?.let { return it }
            val waiter = CompletableDeferred<List<InstalledApp>>()
            appsWaiter = waiter
            send(SamsungMessages.installedApps())
            val list = withTimeoutOrNull(config.appListTimeout) { waiter.await() }
            return list?.takeIf { it.isNotEmpty() }?.also { apps = it }
        }

        fun close() {
            job.cancel()
            socket.close()
        }

        private fun onEvent(event: String, data: JsonElement?) {
            when (event) {
                SamsungMessages.EVENT_IME_START -> _keyboardActive.value = true
                SamsungMessages.EVENT_IME_END -> _keyboardActive.value = false
                SamsungMessages.EVENT_INSTALLED_APPS -> appsWaiter?.complete(SamsungMessages.parseInstalledApps(data))
            }
        }

        private suspend fun pollPower() {
            var failures = 0
            while (currentCoroutineContext().isActive) {
                withTimeoutOrNull(config.pollInterval) { powerRefresh.receive() }
                try {
                    fetchDeviceInfo()
                    failures = 0
                } catch (e: TvException) {
                    if (++failures >= MAX_POLL_FAILURES) {
                        onConnectionLost(this)
                        return
                    }
                }
            }
        }
    }

    // ---- credentials ---------------------------------------------------------------------------

    private suspend fun get(key: String): String? = credentialStore.get(credentialScope, key)?.decodeToString()

    private suspend fun put(key: String, value: String) =
        credentialStore.put(credentialScope, key, value.encodeToByteArray())

    private suspend fun remove(key: String) = credentialStore.remove(credentialScope, key)

    companion object {
        /** Secure WebSocket port (`wss`, token-based). */
        const val DEFAULT_PORT = 8002

        /** Plain port: REST `/api/v2/` and the legacy `ws` channel. */
        const val LEGACY_PORT = 8001

        /** Name shown on the TV's "Allow / Deny" prompt and in its device list. */
        const val CLIENT_NAME = "Remoto"

        internal const val KEY_TOKEN = "token"
        internal const val KEY_FINGERPRINT = "fingerprint"
        internal const val KEY_TRANSPORT = "transport"
        private const val MAX_POLL_FAILURES = 3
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
