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
 * **Keys** go through one persistent ADB shell ([PersistentShell], opened at connect) — no ADB stream setup per
 * press. At connect the controller probes the TV's input devices ([InputProbe]); when one of them (normally the Fire
 * TV remote) can be written, keys are injected as raw input events with the native `sendevent` (a few ms on the TV),
 * mapped through the device's own key layout so each key produces the same Android key as `input keyevent` would.
 * [KeyAction.DOWN]/[KeyAction.UP] are then a real hold (released on disconnect, and by a watchdog on the TV if the
 * UP never arrives). Keys the device cannot produce, power keys, and every key when no device is usable (probe failed,
 * device not writable, SELinux denial) use `input keyevent` — still slow on Fire OS (~0.5–1.5 s: it starts a JVM),
 * but written to the persistent shell. Presses queued while a previous write runs are coalesced. [inputPath] tells
 * which path is in use.
 *
 * **Text** uses `input text` on the persistent shell; see [ShellCommands.inputText] for what can be typed (printable
 * ASCII; accents are stripped) and how it is quoted. **Apps** start through their launcher activity, trying
 * Fire-TV-specific package names first, on a one-shot shell once the persistent shell has run what was queued before.
 *
 * **Pointer** (for web browsers): a real mouse device written with `sendevent` when one exists, otherwise a virtual
 * cursor tracked here with `input mouse tap` clicks and no visible cursor; moves are coalesced to one command per
 * `pointerInterval` (120 ms). See [PointerCommands] and [PointerPath].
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

    /**
     * No [TvCapability.POINTER]: without a physical mouse Fire OS draws no cursor for injected events, so a
     * "pointer mode" would click blind. [movePointer]/[pointerClick]/[scroll] still work (a real mouse device is used
     * when one is attached) for callers that ask explicitly, but the UI offers arrow navigation instead.
     */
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

    private val _inputPath = MutableStateFlow<String?>(null)

    /**
     * Diagnostic: how keys are injected on the current connection (`null` while not connected), e.g.
     * `sendevent /dev/input/event3 "Amazon Fire TV Remote" via /system/usr/keylayout/Vendor_1949_Product_0404.kl
     * (24 keys, others via input keyevent)` or `input keyevent (persistent shell): no writable input device`.
     */
    val inputPath: StateFlow<String?> = _inputPath.asStateFlow()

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
            session?.let {
                it.releaseHeldKeys()
                it.close()
            }
            session = null
        }
        _inputPath.value = null
        _powerState.value = PowerState.UNKNOWN
        _connectionState.value = ConnectionState.Disconnected
    }

    override suspend fun sendKey(key: RemoteKey, action: KeyAction) {
        val active = activeSession()
        active.run(Request.Key(key, action))
        if (key in POWER_KEYS && action != KeyAction.UP) active.refreshPowerSoon()
    }

    /** Types [text] (see [ShellCommands.inputText] for the characters `input text` can produce). */
    override suspend fun sendText(text: String) {
        val commands = ShellCommands.inputText(text)
        if (commands.isEmpty()) return
        activeSession().run(Request.Lines(commands))
    }

    /** Relative cursor move, coalesced (see [PointerPath]); without a mouse device the cursor is not visible. */
    override suspend fun movePointer(dx: Int, dy: Int) {
        if (dx == 0 && dy == 0) return
        activeSession().pointerMove(dx, dy)
    }

    override suspend fun pointerClick() = activeSession().pointerClick()

    override suspend fun scroll(dx: Int, dy: Int) {
        if (dx == 0 && dy == 0) return
        activeSession().pointerScroll(dx, dy)
    }

    /** Diagnostic: how pointer events are sent on the current session (`null` until the first pointer use). */
    internal suspend fun pointerPath(): PointerPath? = session?.currentPointerPath()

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
    private suspend fun install(adb: AdbSession): Session {
        session?.let {
            it.releaseHeldKeys()
            it.close()
        }
        _inputPath.value = "probing"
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
        _inputPath.value = null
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

        /** A key, injected through the persistent shell. */
        class Key(val key: RemoteKey, val action: KeyAction) : Request {
            override val result = CompletableDeferred<String>()
        }

        /** Command lines written to the persistent shell (no output). */
        class Lines(val lines: List<String>) : Request {
            override val result = CompletableDeferred<String>()
        }

        /** A command whose output is needed: a one-shot shell, run after what the persistent shell has queued. */
        class Shell(val command: String) : Request {
            override val result = CompletableDeferred<String>()
        }
    }

    /** How keys are injected on a session. */
    private sealed interface InputPath {
        val description: String

        data class KeyEvents(val reason: String, val persistent: Boolean) : InputPath {
            override val description: String
                get() = "input keyevent (${if (persistent) "persistent" else "one-shot"} shell): $reason"
        }

        data class Raw(val raw: RawInputDevice, val persistent: Boolean) : InputPath {
            override val description: String
                get() = "sendevent ${raw.device.path} \"${raw.device.name}\" via " +
                    "${raw.layoutFile ?: "built-in Generic.kl"} (${raw.scanCodes.size} keys, others via input keyevent)" +
                    if (persistent) "" else " over one-shot shells"
        }
    }

    /**
     * A live ADB connection with its persistent shell, its command worker (one request at a time, consecutive key
     * presses coalesced), its input-device probe and its power-state poller.
     */
    private inner class Session(private val adb: AdbSession) {
        private val job = SupervisorJob(scope.coroutineContext[Job])
        private val sessionScope = CoroutineScope(scope.coroutineContext + job)
        private val requests = Channel<Request>(Channel.UNLIMITED)
        private val powerRefresh = Channel<Unit>(Channel.CONFLATED)
        private val reprobe = Channel<Unit>(Channel.CONFLATED)
        private val shell = PersistentShell(adb) { marker ->
            if (marker == RawKeyCommands.RAW_FAILED) {
                input = InputPath.KeyEvents("sendevent failed, probing again", persistent = true)
                reprobe.trySend(Unit)
            }
        }
        private val probed = CompletableDeferred<Unit>()

        @Volatile private var input: InputPath = InputPath.KeyEvents("probing", persistent = true)
            set(value) {
                field = value
                if (session === this) _inputPath.value = value.description
            }

        /** Raw keys held down (DOWN sent, UP not yet), with the device they were pressed on. */
        private val held = java.util.concurrent.ConcurrentHashMap<RemoteKey, Pair<String, Int>>()

        private val pointerMoves = MoveCoalescer(config.pointerInterval.inWholeMilliseconds)
        private val pointerSignal = Channel<Unit>(Channel.CONFLATED)
        private val pointerLock = Mutex()
        private val moveLock = Mutex()
        @Volatile private var pointerPath: PointerPath? = null

        fun start() {
            sessionScope.launch { prepareInput() }
            sessionScope.launch { processRequests() }
            sessionScope.launch { pollPower() }
            sessionScope.launch { flushPointerMoves() }
        }

        // ---- pointer ----

        fun currentPointerPath(): PointerPath? = pointerPath

        fun pointerMove(dx: Int, dy: Int) {
            pointerMoves.add(dx, dy)
            pointerSignal.trySend(Unit)
        }

        suspend fun pointerClick() {
            flushMoves()
            val line = when (val path = pointerPath()) {
                is PointerPath.RawMouse -> PointerCommands.rawClick(path.device)
                is PointerPath.Injected -> PointerCommands.injectedTap(path.cursor.x, path.cursor.y)
            }
            run(Request.Lines(listOf(line)))
        }

        suspend fun pointerScroll(dx: Int, dy: Int) {
            flushMoves()
            val line = when (val path = pointerPath()) {
                is PointerPath.RawMouse -> PointerCommands.rawScroll(path.device, dx, dy)
                is PointerPath.Injected -> PointerCommands.injectedScroll(path.cursor, dx, dy)
            } ?: return
            run(Request.Lines(listOf(line)))
        }

        /** Sends the coalesced moves, at most one command per `pointerInterval`. */
        private suspend fun flushPointerMoves() {
            for (signal in pointerSignal) {
                delay(pointerMoves.waitBeforeFlush(now()))
                try {
                    flushMoves()
                } catch (e: TvException) {
                    // A failed move is not worth an error: the next one retries.
                }
            }
        }

        private suspend fun flushMoves() = moveLock.withLock {
            val (dx, dy) = pointerMoves.take(now()) ?: return@withLock
            when (val path = pointerPath()) {
                is PointerPath.RawMouse -> run(Request.Lines(listOf(PointerCommands.rawMove(path.device, dx, dy))))
                is PointerPath.Injected -> path.cursor.moveBy(dx, dy)
            }
        }

        /** Chosen on first use: a writable mouse device, else a virtual cursor over the `wm size` screen. */
        private suspend fun pointerPath(): PointerPath = pointerLock.withLock {
            pointerPath?.let { return it }
            val mouse = PointerCommands.findMouse(Getevent.parse(runProbe(Getevent.COMMAND)))
            val path = if (mouse != null && PointerCommands.WRITABLE_MARKER in runProbe(PointerCommands.writableProbe(mouse.path))) {
                PointerPath.RawMouse(mouse.path)
            } else {
                val (width, height) = PointerCommands.parseScreenSize(runProbe(PointerCommands.SCREEN_SIZE)) ?: DEFAULT_SCREEN
                PointerPath.Injected(VirtualCursor(width, height))
            }
            path.also { pointerPath = it }
        }

        private fun now() = System.nanoTime() / 1_000_000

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

        /** Sends key-ups for held keys (best effort, bounded), so no key stays down when the app lets go. */
        suspend fun releaseHeldKeys() {
            val lines = held.values.map { (device, scanCode) -> RawKeyCommands.release(device, scanCode) }
            held.clear()
            if (lines.isEmpty()) return
            withTimeoutOrNull(RELEASE_TIMEOUT) {
                try {
                    shell.write(lines)
                } catch (e: TvException) {
                    // The TV-side watchdog releases them.
                }
            }
        }

        fun close() {
            requests.close()
            pointerSignal.close()
            job.cancel()
            shell.close()
            adb.close()
            while (true) {
                val pending = requests.tryReceive().getOrNull() ?: break
                pending.result.completeExceptionally(closedError())
            }
        }

        // ---- input path ----

        private suspend fun prepareInput() {
            try {
                shell.open()
                probeInput()
            } catch (e: TvException) {
                if (e.error == TvError.Unreachable) return onConnectionLost(this)
            } finally {
                probed.complete(Unit)
            }
            var attempts = 0
            for (unit in reprobe) {
                if (++attempts > MAX_REPROBES) break
                delay(REPROBE_DELAY)
                try {
                    probeInput()
                } catch (e: TvException) {
                    if (e.error == TvError.Unreachable) return onConnectionLost(this)
                }
            }
        }

        /** Lists the input devices and picks one for `sendevent`, or falls back to `input keyevent`. */
        private suspend fun probeInput() {
            val persistent = !shell.unavailable
            val candidates = InputProbe.rank(Getevent.parse(runProbe(Getevent.COMMAND)))
                .take(InputProbe.MAX_CANDIDATES)
            input = if (candidates.isEmpty()) {
                InputPath.KeyEvents("no input device with D-pad keys", persistent)
            } else {
                val probes = InputProbe.parseProbe(runProbe(InputProbe.probeScript(candidates)))
                InputProbe.choose(candidates, probes)?.let { InputPath.Raw(it, persistent) }
                    ?: InputPath.KeyEvents("no writable input device with a D-pad layout", persistent)
            }
        }

        /** A probe command; anything but a lost connection just means "no output". */
        private suspend fun runProbe(command: String): String = try {
            adb.shell(command)
        } catch (e: TvException) {
            if (e.error == TvError.Unreachable) throw e
            ""
        }

        // ---- requests ----

        private suspend fun processRequests() {
            var carried: Request? = null
            var waitedForProbe = false
            while (true) {
                val first = carried ?: requests.receiveCatching().getOrNull() ?: return
                carried = null
                if (first is Request.Key && !waitedForProbe) {
                    // The very first keys wait (briefly) for the probe, so they already take the fast path.
                    withTimeoutOrNull(config.probeWait) { probed.await() }
                    waitedForProbe = true
                }
                val batch = mutableListOf(first)
                if (first is Request.Key) {
                    while (batch.size < MAX_KEY_BATCH) {
                        val next = requests.tryReceive().getOrNull() ?: break
                        if (next is Request.Key && next.action == first.action) batch += next else {
                            carried = next
                            break
                        }
                    }
                }
                execute(batch.filter { it.result.isActive })
            }
        }

        private suspend fun execute(batch: List<Request>) {
            val first = batch.firstOrNull() ?: return
            try {
                val output = when (first) {
                    is Request.Shell -> {
                        shell.sync(config.syncTimeout)
                        adb.shell(first.command)
                    }
                    is Request.Lines -> {
                        shell.write(first.lines)
                        ""
                    }
                    is Request.Key -> {
                        shell.write(keyLines(batch.map { (it as Request.Key).key }, first.action))
                        ""
                    }
                }
                batch.forEach { it.result.complete(output) }
            } catch (e: TvException) {
                batch.forEach { it.result.completeExceptionally(e) }
                if (e.error == TvError.Unreachable) onConnectionLost(this)
            } finally {
                // Cancelled by close(): no-op for the requests completed above.
                batch.forEach { it.result.completeExceptionally(closedError()) }
            }
        }

        /**
         * Shell lines for [keys] (all with [action]), in order: a `sendevent` line per key the raw device can
         * produce, consecutive other keys merged into one `input keyevent`.
         */
        private fun keyLines(keys: List<RemoteKey>, action: KeyAction): List<String> {
            val raw = (input as? InputPath.Raw)?.raw
            val lines = mutableListOf<String>()
            val keyEvents = mutableListOf<Int>()
            fun flushKeyEvents() {
                if (keyEvents.isNotEmpty()) lines += ShellCommands.keyEvents(keyEvents, action == KeyAction.DOWN)
                keyEvents.clear()
            }
            for (key in keys) {
                if (action == KeyAction.UP) {
                    // Only raw holds can be released; `input keyevent --longpress` already ended by itself.
                    val (device, scanCode) = held.remove(key) ?: continue
                    flushKeyEvents()
                    lines += RawKeyCommands.release(device, scanCode)
                    continue
                }
                val scanCode = raw?.scanCodes?.get(key)
                if (raw == null || scanCode == null) {
                    keyEvents += key.fireTvKeyCode
                    continue
                }
                flushKeyEvents()
                val device = raw.device.path
                lines += if (action == KeyAction.DOWN) {
                    held[key] = device to scanCode
                    RawKeyCommands.hold(device, scanCode, key.fireTvKeyCode)
                } else {
                    RawKeyCommands.press(device, scanCode, key.fireTvKeyCode)
                }
            }
            flushKeyEvents()
            return lines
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

        private val DEFAULT_SCREEN = 1920 to 1080
        private const val MAX_KEY_BATCH = 20
        private const val MAX_REPROBES = 5
        private val REPROBE_DELAY = 1.seconds
        private val RELEASE_TIMEOUT = 1.seconds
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
    /** How long the first key after connecting waits for the input-device probe (else it uses `input keyevent`). */
    val probeWait: Duration = 3.seconds,
    /** How long an app launch waits for the persistent shell to run what was queued before it. */
    val syncTimeout: Duration = 3.seconds,
    /** At most one pointer move command per this interval (`input`/`sendevent` are slow on Fire OS). */
    val pointerInterval: Duration = 120.milliseconds,
)
