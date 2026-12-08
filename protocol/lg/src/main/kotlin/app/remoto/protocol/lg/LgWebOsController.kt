package app.remoto.protocol.lg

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
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * [TvController] for LG webOS TVs over SSAP (JSON over WebSocket).
 *
 * **Transport.** `wss://<host>:3001` first (2018+ firmware; webOS 2022+ often refuses plain WebSocket), then
 * `ws://<host>:3000`. The TV's self-signed certificate is trusted on first use: its SHA-256 fingerprint is pinned
 * (CredentialStore scope `lg:<deviceId>`, key [KEY_CERT_FINGERPRINT]) after the first successful registration over
 * TLS, and from then on only `wss` with that certificate is used. A different certificate (factory reset, MITM)
 * is never sent the client key: the pin and the key are dropped and the TV must be paired again.
 * [TvDevice.port] `3000` forces `ws`, `3001` forces `wss`, any other port tries `wss` then `ws` on it.
 *
 * **Pairing** ([PairingMethod.ACCEPT_ON_TV]). The client key the TV returns on `registered` is stored under
 * [KEY_CLIENT_KEY]. [connect] without a stored key fails fast with [TvError.PairingRequired] without showing
 * anything on the TV. With a stale key the TV shows its prompt by itself: [connect] then reports
 * [TvError.PairingRequired] while the prompt stays open, and [startPairing]/[finishPairing] continue that same
 * attempt. [startPairing] sends `register` and returns [PairingMethod.ACCEPT_ON_TV] once the TV shows the prompt
 * ([PairingMethod.NONE] if the TV registered us without one); [finishPairing] ignores its code and waits (45 s) for
 * the user: denial, timeout or a closed socket ⇒ [TvError.PairingRejected].
 *
 * **Commands.** SSAP requests are correlated by id with a timeout. D-pad, number, colour and other remote buttons go
 * through the TV's pointer-input socket (`getPointerInputSocket`), opened on first use and reopened on failure;
 * volume, channel, media, power and text keys use their dedicated SSAP URIs (see [LgKeys]). The pointer socket has
 * no press-and-hold: [KeyAction.DOWN] sends one press, [KeyAction.UP] is ignored.
 *
 * **State.** Volume (`audio/getVolume`) and power (`tvpower/power/getPowerState`) are subscriptions, so they update
 * live. A dropped socket ⇒ [ConnectionState.Failed] with [TvError.Unreachable].
 *
 * **Power on** from standby needs Wake-on-LAN, which the app sends; [fetchMacAddress] reads the MAC for it.
 */
class LgWebOsController internal constructor(
    override val device: TvDevice,
    private val credentialStore: CredentialStore,
    private val httpClient: OkHttpClient,
    ioDispatcher: CoroutineDispatcher,
    private val config: LgConfig,
) : TvController {

    override val capabilities: Set<TvCapability> = setOf(
        TvCapability.KEYS,
        TvCapability.TEXT_INPUT,
        TvCapability.APP_LAUNCH,
        TvCapability.VOLUME_SET,
        TvCapability.VOLUME_STATE,
        TvCapability.POWER_STATE,
        TvCapability.POINTER,
    )

    private val _connectionState = MutableStateFlow<ConnectionState>(ConnectionState.Disconnected)
    override val connectionState: StateFlow<ConnectionState> = _connectionState.asStateFlow()

    private val _volume = MutableStateFlow<VolumeState?>(null)
    override val volume: StateFlow<VolumeState?> = _volume.asStateFlow()

    private val _powerState = MutableStateFlow(PowerState.UNKNOWN)
    override val powerState: StateFlow<PowerState> = _powerState.asStateFlow()

    private val scope = CoroutineScope(SupervisorJob() + ioDispatcher)
    private val credentialScope = "lg:${device.id}"

    /** Guards [session] and [pairing]. */
    private val lock = Mutex()
    @Volatile private var session: Session? = null
    private var pairing: Attempt? = null

    override suspend fun connect() {
        if (session != null) {
            _connectionState.value = ConnectionState.Connected
            return
        }
        _connectionState.value = ConnectionState.Connecting
        val clientKey = storedClientKey()
        val attempt = lock.withLock {
            if (session != null) {
                _connectionState.value = ConnectionState.Connected
                return
            }
            pairing ?: clientKey?.let { newAttempt(it, interactive = false) }
        }
        if (attempt == null) {
            awaitingApproval()
            throw TvException(TvError.PairingRequired, "${device.name} is not paired yet")
        }
        val connected = try {
            awaitConnectedOrPrompt(attempt)
        } catch (e: TvException) {
            if (e.error == TvError.PairingRequired || e.error == TvError.PairingRejected) {
                awaitingApproval()
                throw TvException(TvError.PairingRequired, e.message, e)
            }
            _connectionState.value = ConnectionState.Failed(e.error)
            throw e
        } catch (e: CancellationException) {
            throw attemptCancelled(e)
        }
        if (!connected) {
            awaitingApproval()
            throw TvException(TvError.PairingRequired, "Accept the connection request on ${device.name}")
        }
    }

    /**
     * Sends `register` so the TV shows its "allow this device?" prompt. Returns [PairingMethod.ACCEPT_ON_TV] while
     * it is showing, or [PairingMethod.NONE] when the TV accepted the stored key (the controller is then connected).
     */
    override suspend fun startPairing(): PairingMethod {
        val attempt = lock.withLock {
            if (session != null) return PairingMethod.NONE
            pairing ?: newAttempt(storedClientKey(), interactive = true)
        }
        val connected = try {
            awaitConnectedOrPrompt(attempt)
        } catch (e: TvException) {
            if (e.error == TvError.PairingRejected || e.error == TvError.PairingRequired) awaitingApproval()
            else _connectionState.value = ConnectionState.Failed(e.error)
            throw e
        } catch (e: CancellationException) {
            throw attemptCancelled(e)
        }
        if (connected) return PairingMethod.NONE
        awaitingApproval()
        return PairingMethod.ACCEPT_ON_TV
    }

    /**
     * Waits for the user to accept the prompt (started now if needed); [code] is ignored.
     * Denied, not accepted within the pairing timeout, or connection closed ⇒ [TvError.PairingRejected].
     */
    override suspend fun finishPairing(code: String) {
        val attempt = lock.withLock {
            if (session != null) return
            pairing ?: newAttempt(storedClientKey(), interactive = true)
        }
        try {
            attempt.result.await()
        } catch (e: TvException) {
            val error = when (e.error) {
                TvError.PairingRequired, TvError.PairingRejected, TvError.Timeout -> TvError.PairingRejected
                else -> e.error
            }
            if (error == TvError.PairingRejected) awaitingApproval()
            else _connectionState.value = ConnectionState.Failed(error)
            throw TvException(error, e.message, e)
        } catch (e: CancellationException) {
            throw attemptCancelled(e)
        }
    }

    override suspend fun disconnect() {
        lock.withLock {
            pairing?.result?.cancel()
            pairing = null
            session?.close()
            session = null
        }
        _volume.value = null
        _powerState.value = PowerState.UNKNOWN
        _connectionState.value = ConnectionState.Disconnected
    }

    override suspend fun sendKey(key: RemoteKey, action: KeyAction) {
        if (action == KeyAction.UP) return
        val active = activeSession()
        when (val command = LgKeys.command(key)) {
            is LgCommand.Button -> active.button(command.name)
            is LgCommand.Request -> {
                active.request(command.uri, command.payload)
                if (command.uri == Ssap.TURN_OFF) _powerState.value = PowerState.STANDBY
            }
            is LgCommand.Launch -> active.launch(command.appId)
            LgCommand.ToggleMute -> {
                val muted = _volume.value?.muted
                if (muted == null) {
                    active.button("MUTE")
                } else {
                    active.request(Ssap.SET_MUTE, buildJsonObject { put("mute", !muted) })
                    _volume.update { it?.copy(muted = !muted) }
                }
            }
            LgCommand.PlayPause -> {
                val pause = active.pauseNext
                active.request(if (pause) Ssap.PAUSE else Ssap.PLAY)
                active.pauseNext = !pause
            }
            LgCommand.PowerToggle -> if (_powerState.value == PowerState.STANDBY) {
                active.turnOnScreen()
            } else {
                active.request(Ssap.TURN_OFF)
                _powerState.value = PowerState.STANDBY
            }
            LgCommand.PowerOn -> active.turnOnScreen()
        }
    }

    /** Moves the webOS cursor by ([dx], [dy]) TV pixels (shows the Magic Remote pointer, e.g. in the web browser). */
    override suspend fun movePointer(dx: Int, dy: Int) {
        if (dx == 0 && dy == 0) return
        activeSession().pointerFrame(PointerSocket.moveFrame(dx, dy))
    }

    /** Clicks where the webOS cursor is. */
    override suspend fun pointerClick() {
        activeSession().pointerFrame(PointerSocket.CLICK_FRAME)
    }

    /** Scrolls the page under the cursor (positive [dy] = down). */
    override suspend fun scroll(dx: Int, dy: Int) {
        if (dx == 0 && dy == 0) return
        activeSession().pointerFrame(PointerSocket.scrollFrame(dx, dy))
    }

    /** Inserts [text] into the focused text field (the TV's on-screen keyboard must be open). */
    override suspend fun sendText(text: String) {
        if (text.isEmpty()) return
        activeSession().request(
            Ssap.INSERT_TEXT,
            buildJsonObject {
                put("text", text)
                put("replace", 0)
            },
        )
    }

    /**
     * Launches [app] by its known webOS id, falling back to the installed launch points (matched by id/title).
     * Throws [TvError.Protocol] when the app is not installed.
     */
    override suspend fun launchApp(app: KnownApp) {
        val active = activeSession()
        val knownId = LgApps.appIds(app).firstOrNull()
        var failure: TvException? = null
        if (knownId != null) {
            try {
                return active.launch(knownId)
            } catch (e: TvException) {
                if (e.error !is TvError.Protocol) throw e
                failure = e
            }
        }
        val point = LgApps.find(app, active.launchPoints())
            ?: throw TvException(TvError.Protocol("${app.displayName} is not installed on ${device.name}"), cause = failure)
        if (point.id == knownId && failure != null) throw failure
        active.launch(point.id)
    }

    override suspend fun setVolume(level: Int) {
        val active = activeSession()
        val max = _volume.value?.max ?: LgPayloads.DEFAULT_MAX_VOLUME
        val target = level.coerceIn(0, max)
        active.request(Ssap.SET_VOLUME, buildJsonObject { put("volume", target) })
        _volume.update { it?.copy(level = target) }
    }

    /**
     * The TV's MAC address for Wake-on-LAN (`AA:BB:CC:DD:EE:FF`), or `null` when not connected or not reported.
     * Prefers the interface the TV is connected on (`connectionmanager/getStatus`), then wired, then Wi-Fi;
     * falls back to `system/getSystemInfo`.
     */
    suspend fun fetchMacAddress(): String? {
        val active = session ?: return null
        val connectedInterface = try {
            LgPayloads.connectedInterface(active.request(Ssap.CONNECTION_STATUS))
        } catch (e: TvException) {
            null
        }
        try {
            LgPayloads.connectionMacs(active.request(Ssap.CONNECTION_INFO), connectedInterface).firstOrNull()
                ?.let { return it }
        } catch (e: TvException) {
            // Older firmware / missing permission: try the system info.
        }
        return try {
            LgPayloads.findMac(active.request(Ssap.SYSTEM_INFO))
        } catch (e: TvException) {
            null
        }
    }

    /** Forgets this TV's client key and pinned certificate (the next connection needs the prompt again). */
    suspend fun forgetPairing() {
        disconnect()
        credentialStore.remove(credentialScope, KEY_CLIENT_KEY)
        credentialStore.remove(credentialScope, KEY_CERT_FINGERPRINT)
    }

    // ---- connection --------------------------------------------------------------------------------

    private suspend fun storedClientKey(): String? =
        credentialStore.get(credentialScope, KEY_CLIENT_KEY)?.decodeToString()?.takeIf { it.isNotBlank() }

    private suspend fun storedPin(): String? =
        credentialStore.get(credentialScope, KEY_CERT_FINGERPRINT)?.decodeToString()?.takeIf { it.isNotBlank() }

    /** Starts a registration attempt and makes it the current one. Call under [lock]. */
    private fun newAttempt(clientKey: String?, interactive: Boolean): Attempt =
        Attempt(clientKey, interactive).also {
            pairing = it
            it.result.start()
        }

    /** `true` once connected, `false` as soon as the TV shows its prompt. */
    private suspend fun awaitConnectedOrPrompt(attempt: Attempt): Boolean = select {
        attempt.result.onAwait { true }
        attempt.prompted.onAwait { false }
    }

    private fun awaitingApproval() {
        _connectionState.value = ConnectionState.PairingRequired(PairingMethod.ACCEPT_ON_TV)
    }

    /** The attempt was abandoned by [disconnect]; rethrows if the caller itself is cancelled. */
    private suspend fun attemptCancelled(cause: CancellationException): TvException {
        currentCoroutineContext().ensureActive()
        return TvException(TvError.PairingRejected, "Pairing attempt abandoned", cause)
    }

    private class Opened(val socket: SsapSocket, val client: OkHttpClient, val trust: PinningTrustManager?)

    /** wss then ws (see the class doc); throws [CertificateChangedException] when the pinned certificate differs. */
    private suspend fun openMain(pin: String?): Opened {
        var failure: TvException? = null
        for ((secure, port) in endpoints(pin != null)) {
            val trust = if (secure) PinningTrustManager(pin) else null
            val client = trust?.applyTo(httpClient) ?: httpClient
            val socket = SsapSocket("${if (secure) "wss" else "ws"}://${device.host.asUrlHost()}:$port/")
            try {
                socket.open(client, config.openTimeout, trust)
                return Opened(socket, client, trust)
            } catch (e: TvException) {
                failure = e
            }
        }
        throw failure ?: TvException(TvError.Unreachable)
    }

    private fun endpoints(pinned: Boolean): List<Pair<Boolean, Int>> = when (val port = device.port) {
        null -> buildList {
            add(true to config.securePort)
            if (!pinned) add(false to config.plainPort)
        }
        DEFAULT_PLAIN_PORT -> listOf(false to port)
        DEFAULT_SECURE_PORT -> listOf(true to port)
        else -> if (pinned) listOf(true to port) else listOf(true to port, false to port)
    }

    /** One `register` exchange on a fresh socket; installs the session when the TV accepts. */
    private inner class Attempt(private val clientKey: String?, private val interactive: Boolean) {
        val prompted = CompletableDeferred<Unit>()
        val result: Deferred<Unit> = scope.async(start = CoroutineStart.LAZY) {
            try {
                run()
            } finally {
                withContext(NonCancellable) {
                    lock.withLock { if (pairing === this@Attempt) pairing = null }
                }
            }
        }

        private suspend fun run() {
            var key = clientKey
            var pin = storedPin()
            val opened = try {
                openMain(pin)
            } catch (e: CertificateChangedException) {
                // Never hand the client key to a certificate we do not know.
                credentialStore.remove(credentialScope, KEY_CLIENT_KEY)
                credentialStore.remove(credentialScope, KEY_CERT_FINGERPRINT)
                if (!interactive) throw TvException(TvError.PairingRequired, "The TV's certificate changed", e)
                key = null
                pin = null
                openMain(null)
            }
            val newKey = try {
                opened.socket.register(
                    LgManifest.registerPayload(key),
                    config.responseTimeout,
                    config.pairingTimeout,
                ) {
                    prompted.complete(Unit)
                    awaitingApproval()
                }
            } catch (e: Throwable) {
                opened.socket.close()
                if (key != null && e is TvException && e.error == TvError.PairingRejected) {
                    credentialStore.remove(credentialScope, KEY_CLIENT_KEY)
                }
                throw e
            }
            try {
                if (newKey != key) credentialStore.put(credentialScope, KEY_CLIENT_KEY, newKey.encodeToByteArray())
                val fingerprint = opened.trust?.seen
                if (fingerprint != null && fingerprint != pin) {
                    credentialStore.put(credentialScope, KEY_CERT_FINGERPRINT, fingerprint.encodeToByteArray())
                }
                lock.withLock {
                    if (pairing !== this@Attempt) throw CancellationException("Pairing attempt superseded")
                    pairing = null
                    install(opened)
                }
            } catch (e: Throwable) {
                opened.socket.close()
                throw e
            }
        }
    }

    /** Replaces the current session. Call under [lock]. */
    private fun install(opened: Opened) {
        session?.close()
        val created = Session(opened.socket, opened.client)
        session = created
        _connectionState.value = ConnectionState.Connected
        created.start()
    }

    private suspend fun onConnectionLost(lost: Session) {
        lock.withLock {
            if (session !== lost) return
            session = null
            lost.close()
        }
        _volume.value = null
        // Keep STANDBY when the TV dropped us because it was turned off.
        if (_powerState.value != PowerState.STANDBY) _powerState.value = PowerState.UNKNOWN
        _connectionState.value = ConnectionState.Failed(TvError.Unreachable)
    }

    private fun activeSession(): Session = session ?: throw TvException(
        if (_connectionState.value is ConnectionState.PairingRequired) TvError.PairingRequired else TvError.Unreachable,
        "Not connected to ${device.name}",
    )

    // ---- session -----------------------------------------------------------------------------------

    /** A registered SSAP socket with its subscriptions and the lazily opened pointer-input socket. */
    private inner class Session(private val socket: SsapSocket, private val client: OkHttpClient) {
        private val job = SupervisorJob(scope.coroutineContext[Job])
        private val sessionScope = CoroutineScope(scope.coroutineContext + job)
        private val pointerLock = Mutex()
        @Volatile private var pointer: PointerSocket? = null
        @Volatile private var launchPoints: List<LgLaunchPoint>? = null
        @Volatile var pauseNext = true

        fun start() {
            socket.onDropped = { scope.launch { onConnectionLost(this@Session) } }
            if (socket.isClosed) scope.launch { onConnectionLost(this@Session) }
            sessionScope.launch { watchVolume() }
            sessionScope.launch { watchPower() }
        }

        suspend fun request(uri: String, payload: kotlinx.serialization.json.JsonObject? = null) =
            socket.request(uri, payload, config.requestTimeout)

        suspend fun launch(appId: String) {
            request(Ssap.LAUNCH, buildJsonObject { put("id", appId) })
        }

        suspend fun launchPoints(): List<LgLaunchPoint> =
            launchPoints ?: LgPayloads.launchPoints(request(Ssap.LAUNCH_POINTS)).also { launchPoints = it }

        /** Best effort: wakes the panel from "Screen Off"; a TV in standby needs Wake-on-LAN instead. */
        suspend fun turnOnScreen() {
            try {
                request(Ssap.TURN_ON_SCREEN, buildJsonObject { put("standbyMode", "active") })
            } catch (e: TvException) {
                if (e.error == TvError.Unreachable) throw e
            }
        }

        /** Sends a button on the pointer socket, reopening it once when it was closed. */
        suspend fun button(name: String) = pointerFrame(PointerSocket.buttonFrame(name))

        /** Sends one raw frame on the pointer socket, reopening it once when it was closed. */
        suspend fun pointerFrame(frame: String) {
            repeat(2) {
                val pointer = pointerSocket()
                if (pointer.send(frame)) return
                pointerLock.withLock {
                    if (this.pointer === pointer) this.pointer = null
                }
                pointer.close()
            }
            throw TvException(TvError.Protocol("Pointer input socket unavailable"))
        }

        private suspend fun pointerSocket(): PointerSocket = pointerLock.withLock {
            pointer?.takeIf { !it.isClosed }?.let { return it }
            val path = request(Ssap.POINTER_SOCKET).string("socketPath")
                ?: throw TvException(TvError.Protocol("getPointerInputSocket returned no socketPath"))
            var failure: TvException? = null
            for (url in pointerUrls(path)) {
                val candidate = PointerSocket(url)
                try {
                    candidate.open(client, config.openTimeout)
                    pointer = candidate
                    return candidate
                } catch (e: TvException) {
                    failure = e
                } catch (e: CertificateChangedException) {
                    failure = TvException(TvError.Protocol("Pointer socket certificate mismatch"), cause = e)
                }
            }
            throw failure ?: TvException(TvError.Protocol("Pointer input socket unavailable"))
        }

        /** The path as given; when we talk TLS and the TV answers a `ws://…:3000` path, also its `wss://…:3001` twin. */
        private fun pointerUrls(path: String): List<String> {
            if (!socket.url.startsWith("wss://") || !path.startsWith("ws://")) return listOf(path)
            val secure = "wss://" + path.removePrefix("ws://").replaceFirst(":$DEFAULT_PLAIN_PORT/", ":$DEFAULT_SECURE_PORT/")
            return listOf(path, secure)
        }

        private suspend fun watchVolume() {
            try {
                socket.subscribe(Ssap.GET_VOLUME, timeout = config.requestTimeout) { payload ->
                    _volume.update { LgPayloads.volume(payload, it) }
                }
            } catch (e: TvException) {
                // Some firmware refuses the subscription: read it once.
                if (e.error == TvError.Unreachable) return
                try {
                    _volume.update { LgPayloads.volume(request(Ssap.GET_VOLUME), it) }
                } catch (ignored: TvException) {
                }
            }
        }

        private suspend fun watchPower() {
            try {
                socket.subscribe(Ssap.POWER_STATE, timeout = config.requestTimeout) { payload ->
                    _powerState.value = LgPayloads.powerState(payload).takeIf { it != PowerState.UNKNOWN } ?: PowerState.ON
                }
            } catch (e: TvException) {
                // Older webOS has no tvpower service: a TV that answers is on.
                if (e.error != TvError.Unreachable) _powerState.value = PowerState.ON
            }
        }

        fun close() {
            job.cancel()
            pointer?.close()
            pointer = null
            socket.close()
        }
    }

    companion object {
        const val DEFAULT_PLAIN_PORT = 3000
        const val DEFAULT_SECURE_PORT = 3001

        /** [CredentialStore] key (scope `lg:<deviceId>`) of the client key returned by `registered`. */
        const val KEY_CLIENT_KEY = "client_key"

        /** [CredentialStore] key of the pinned SHA-256 fingerprint of the TV's TLS certificate. */
        const val KEY_CERT_FINGERPRINT = "cert_sha256"

        private fun String.asUrlHost() = if (contains(':') && !startsWith("[")) "[$this]" else this
    }
}

/** Ports, timeouts and the pairing window of [LgWebOsController]; tests shorten them. */
internal data class LgConfig(
    val securePort: Int = LgWebOsController.DEFAULT_SECURE_PORT,
    val plainPort: Int = LgWebOsController.DEFAULT_PLAIN_PORT,
    /** TCP + TLS + WebSocket upgrade, per endpoint. */
    val openTimeout: Duration = 5.seconds,
    /** How long the TV may take to answer `register` (with `registered` or the prompt). */
    val responseTimeout: Duration = 10.seconds,
    /** How long the user has to accept the prompt on the TV. */
    val pairingTimeout: Duration = 45.seconds,
    /** Max wait for the answer to one SSAP request. */
    val requestTimeout: Duration = 8.seconds,
)
