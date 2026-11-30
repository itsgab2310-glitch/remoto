package app.remoto.protocol.firetv

import app.remoto.core.model.ConnectionState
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
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * [TvController] for Amazon Fire TV (Fire OS, i.e. Android) over ADB on TCP port [DEFAULT_PORT].
 *
 * **Pairing** ([PairingMethod.ACCEPT_ON_TV]). The app has one RSA key per install (see [AdbKeyStore]).
 * [connect] fails fast with [TvError.PairingRequired] while the Fire TV has not authorized it — without showing
 * anything on the TV. [startPairing] opens the connection that makes the TV show "Allow USB debugging?" and returns
 * [PairingMethod.ACCEPT_ON_TV] (or [PairingMethod.NONE], already connected, when the key turns out to be
 * authorized). The user ticks "Always allow from this computer" and presses OK; the controller then becomes
 * [ConnectionState.Connected] by itself. [finishPairing] ignores its code and waits for that outcome (up to the
 * pairing timeout, 45 s by default): denial, timeout or a closed connection ⇒ [TvError.PairingRejected].
 *
 * **Errors.** Port 5555 closed (ADB debugging off, or a Vega OS Fire TV that has no ADB) ⇒
 * `TvError.Protocol(`[ERROR_ADB_DISABLED]`)`; no answer ⇒ [TvError.Unreachable]. A connection lost while connected
 * (failed command, failed poll) ⇒ [ConnectionState.Failed] with [TvError.Unreachable].
 *
 * **Keys** are `input keyevent <code>` shell commands, executed in order. Presses queued while a previous command
 * runs are coalesced into one `input keyevent a b c …` (on Fire OS ≤ 8 every `input` call starts a JVM, ~0.3–1 s;
 * coalescing keeps hold-to-repeat from lagging behind). [KeyAction.DOWN] sends a long press (`--longpress`: e.g.
 * HOME held opens the Fire TV quick menu), [KeyAction.UP] is ignored because `input` cannot hold a key.
 *
 * **Text** uses `input text`; see [ShellCommands.inputText] for what can be typed (printable ASCII; accents are
 * stripped). **Apps** start through their launcher activity, trying Fire-TV-specific package names first.
 *
 * **Power state** comes from `dumpsys power`, polled every `pollInterval` (10 s) while connected and shortly after
 * power keys. Volume is not readable: Fire TV forwards volume keys to the TV/soundbar over HDMI-CEC or IR.
 */
class FireTvController internal constructor(
    override val device: TvDevice,
    private val keyStore: AdbKeyStore,
    private val connector: AdbConnector,
    private val config: FireTvConfig,
    private val ioDispatcher: CoroutineDispatcher,
) : TvController {

    override val capabilities: Set<TvCapability> = setOf(
        TvCapability.KEYS,
        TvCapability.TEXT_INPUT,
        TvCapability.APP_LAUNCH,
        TvCapability.POWER_STATE,
    )

    private val _connectionState = MutableStateFlow<ConnectionState>(ConnectionState.Disconnected)
    override val connectionState: StateFlow<ConnectionState> = _connectionState.asStateFlow()

    override val volume: StateFlow<VolumeState?> = MutableStateFlow<VolumeState?>(null).asStateFlow()

    private val _powerState = MutableStateFlow(PowerState.UNKNOWN)
    override val powerState: StateFlow<PowerState> = _powerState.asStateFlow()

    private val scope = CoroutineScope(SupervisorJob() + ioDispatcher)
    private val port = device.port ?: DEFAULT_PORT

    /** Guards [session] and [pairing]. */
    private val lock = Mutex()
    @Volatile private var session: Session? = null
    private var pairing: Deferred<Session>? = null

    override suspend fun connect() {
        if (session != null) {
            _connectionState.value = ConnectionState.Connected
            return
        }
        _connectionState.value = ConnectionState.Connecting
        try {
            val adb = connector.connect(device.host, port, key(), promptTimeout = null)
            lock.withLock { install(adb) }
        } catch (e: TvException) {
            _connectionState.value = when (e.error) {
                TvError.PairingRequired -> ConnectionState.PairingRequired(PairingMethod.ACCEPT_ON_TV)
                else -> ConnectionState.Failed(e.error)
            }
            throw e
        }
    }

    /**
     * Connects in a way that makes the Fire TV ask "Allow USB debugging?". Returns [PairingMethod.ACCEPT_ON_TV]
     * once the prompt is showing; the connection completes in the background when the user accepts.
     * Returns [PairingMethod.NONE] if the TV already trusted the key (the controller is then connected).
     */
    override suspend fun startPairing(): PairingMethod {
        val prompted = CompletableDeferred<Unit>()
        val attempt = lock.withLock {
            session?.let { return PairingMethod.NONE }
            pairing?.cancel()
            newPairingAttempt { prompted.complete(Unit) }.also { pairing = it }
        }
        return try {
            select<Unit> {
                attempt.onAwait {}
                prompted.onAwait {}
            }
            lock.withLock {
                // Connected already when the key was trusted, or the user accepted the prompt very quickly.
                if (session != null) PairingMethod.NONE else PairingMethod.ACCEPT_ON_TV.also { awaitingApproval() }
            }
        } catch (e: TvException) {
            _connectionState.value = ConnectionState.Failed(e.error)
            throw e
        } catch (e: CancellationException) {
            throw attemptCancelled(e)
        }
    }

    /**
     * Waits for the user to accept the prompt shown by [startPairing] (started now if needed); [code] is ignored.
     * Throws [TvError.PairingRejected] when the user denies it, it times out, or the TV drops the connection.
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
        _powerState.value = PowerState.UNKNOWN
        _connectionState.value = ConnectionState.Disconnected
    }

    override suspend fun sendKey(key: RemoteKey, action: KeyAction) {
        if (action == KeyAction.UP) return
        val active = activeSession()
        active.run(Request.Key(key.fireTvKeyCode, longPress = action == KeyAction.DOWN))
        if (key in POWER_KEYS) active.refreshPowerSoon()
    }

    /** Types [text] (see [ShellCommands.inputText] for the characters `input text` can produce). */
    override suspend fun sendText(text: String) {
        val active = activeSession()
        for (command in ShellCommands.inputText(text)) active.run(Request.Shell(command))
    }

    /** Throws [TvError.Protocol] when none of the app's known Fire TV packages is installed. */
    override suspend fun launchApp(app: KnownApp) {
        val output = activeSession().run(Request.Shell(ShellCommands.launchApp(app.fireTvPackages)))
        if (ShellCommands.LAUNCHED_MARKER !in output) {
            throw TvException(TvError.Protocol("${app.displayName} is not installed on the Fire TV"))
        }
    }

    // ---- connection lifecycle ---------------------------------------------------------------------

    private suspend fun key(): AdbKey = withContext(ioDispatcher) { keyStore.key() }

    /** Starts a prompting connection in the background; when it succeeds the controller connects. Call under [lock]. */
    private fun newPairingAttempt(onPrompt: () -> Unit): Deferred<Session> = scope.async {
        val adb = connector.connect(device.host, port, key(), config.pairingTimeout, onPrompt)
        try {
            lock.withLock {
                ensureActive() // cancelled by disconnect() or a newer attempt while the user was accepting
                if (pairing === coroutineContext.job) pairing = null
                install(adb)
            }
        } catch (e: CancellationException) {
            adb.close()
            throw e
        }
    }

    /** The attempt was abandoned by [disconnect] or a newer [startPairing]; rethrows if the caller itself is cancelled. */
    private suspend fun attemptCancelled(cause: CancellationException): TvException {
        currentCoroutineContext().ensureActive()
        return TvException(TvError.PairingRejected, "Pairing attempt abandoned", cause)
    }

    private fun awaitingApproval() {
        _connectionState.value = ConnectionState.PairingRequired(PairingMethod.ACCEPT_ON_TV)
    }

    /** Replaces the current session with one over [adb]. Call under [lock]. */
    private fun install(adb: AdbSession): Session {
        session?.close()
        return Session(adb).also {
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
        _powerState.value = PowerState.UNKNOWN
        _connectionState.value = ConnectionState.Failed(TvError.Unreachable)
    }

    private fun activeSession(): Session = session ?: throw TvException(
        if (_connectionState.value is ConnectionState.PairingRequired) TvError.PairingRequired else TvError.Unreachable,
        "Not connected to ${device.name}",
    )

    // ---- session -------------------------------------------------------------------------------

    private sealed interface Request {
        val result: CompletableDeferred<String>

        class Key(val keyCode: Int, val longPress: Boolean) : Request {
            override val result = CompletableDeferred<String>()
        }

        class Shell(val command: String) : Request {
            override val result = CompletableDeferred<String>()
        }
    }

    /**
     * A live ADB connection with its command worker (one shell command at a time, consecutive key presses
     * coalesced) and its power-state poller.
     */
    private inner class Session(private val adb: AdbSession) {
        private val job = SupervisorJob(scope.coroutineContext[Job])
        private val sessionScope = CoroutineScope(scope.coroutineContext + job)
        private val requests = Channel<Request>(Channel.UNLIMITED)
        private val powerRefresh = Channel<Unit>(Channel.CONFLATED)

        fun start() {
            sessionScope.launch { processRequests() }
            sessionScope.launch { pollPower() }
        }

        /** Queues [request] and waits for its output. */
        suspend fun run(request: Request): String {
            if (requests.trySend(request).isFailure) throw closedError()
            return try {
                withTimeout(config.commandTimeout) { request.result.await() }
            } catch (e: TimeoutCancellationException) {
                request.result.cancel()
                throw TvException(TvError.Timeout, "Fire TV did not run the command in time", e)
            }
        }

        fun refreshPowerSoon() {
            powerRefresh.trySend(Unit)
        }

        fun close() {
            requests.close()
            job.cancel()
            adb.close()
            while (true) {
                val pending = requests.tryReceive().getOrNull() ?: break
                pending.result.completeExceptionally(closedError())
            }
        }

        private suspend fun processRequests() {
            var carried: Request? = null
            while (true) {
                val first = carried ?: requests.receiveCatching().getOrNull() ?: return
                carried = null
                val batch = mutableListOf(first)
                if (first is Request.Key) {
                    while (batch.size < MAX_KEY_BATCH) {
                        val next = requests.tryReceive().getOrNull() ?: break
                        if (next is Request.Key && next.longPress == first.longPress) batch += next else {
                            carried = next
                            break
                        }
                    }
                }
                execute(batch.filter { it.result.isActive })
            }
        }

        private suspend fun execute(batch: List<Request>) {
            val command = when (val first = batch.firstOrNull() ?: return) {
                is Request.Shell -> first.command
                is Request.Key -> ShellCommands.keyEvents(batch.map { (it as Request.Key).keyCode }, first.longPress)
            }
            try {
                val output = adb.shell(command)
                batch.forEach { it.result.complete(output) }
            } catch (e: TvException) {
                batch.forEach { it.result.completeExceptionally(e) }
                if (e.error == TvError.Unreachable) onConnectionLost(this)
            } finally {
                // Cancelled by close(): no-op for the requests completed above.
                batch.forEach { it.result.completeExceptionally(closedError()) }
            }
        }

        private suspend fun pollPower() {
            while (sessionScope.isActive) {
                try {
                    _powerState.value = ShellCommands.parsePowerState(adb.shell(ShellCommands.POWER_STATE))
                } catch (e: TvException) {
                    if (e.error == TvError.Unreachable) return onConnectionLost(this)
                }
                if (withTimeoutOrNull(config.pollInterval) { powerRefresh.receive() } != null) {
                    delay(POWER_SETTLE_DELAY)
                }
            }
        }
    }

    private fun closedError() = TvException(TvError.Unreachable, "Connection to ${device.name} closed")

    companion object {
        /** adbd's TCP port when "ADB debugging" is on. */
        const val DEFAULT_PORT = 5555

        /**
         * [TvError.Protocol] detail: the Fire TV refused the connection on the ADB port. Ask the user to enable
         * Settings → My Fire TV → Developer options → ADB debugging. Also what a Vega OS Fire TV (no ADB) reports.
         */
        const val ERROR_ADB_DISABLED = "adb_disabled"

        /** [TvError.Protocol] detail: adbd demanded TLS, which this client does not speak. */
        const val ERROR_ADB_TLS = "adb_tls_unsupported"

        private const val MAX_KEY_BATCH = 20
        private val POWER_SETTLE_DELAY = 1500.milliseconds
        private val POWER_KEYS = setOf(RemoteKey.POWER, RemoteKey.POWER_ON, RemoteKey.POWER_OFF)
    }
}

/** Timeouts and intervals of [FireTvController]; tests shorten them. */
internal data class FireTvConfig(
    /** How long [FireTvController.finishPairing] waits for the user to accept the prompt on the TV. */
    val pairingTimeout: Duration = 45.seconds,
    /** Power-state polling period while connected. */
    val pollInterval: Duration = 10.seconds,
    /** Max wait for one queued command (key, text chunk, app launch) to complete. */
    val commandTimeout: Duration = 10.seconds,
)
