package app.remoto.core.connection

import app.remoto.core.model.ConnectionState
import app.remoto.core.model.PairingMethod
import app.remoto.core.model.TvCapability
import app.remoto.core.model.TvController
import app.remoto.core.model.TvControllerFactory
import app.remoto.core.model.TvDevice
import app.remoto.core.model.TvError
import app.remoto.core.model.TvException
import app.remoto.core.model.TvProtocol
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Owns the connection to the currently selected TV.
 *
 * While a connection is wanted ([select] / [connect] until [disconnect]) it keeps one alive:
 * transient failures ([TvError.isTransient]) are retried with [BackoffPolicy] delays, a lost connection is
 * re-established silently, and a retry happens immediately when [NetworkMonitor] reports the local network
 * back. [TvError.PairingRequired] and [TvError.PairingRejected] stop the loop and are surfaced in [state];
 * the UI then drives [startPairing] / [finishPairing].
 */
@Singleton
class TvSessionManager @Inject constructor(
    private val factories: Map<TvProtocol, @JvmSuppressWildcards TvControllerFactory>,
    @param:ConnectionScope private val scope: CoroutineScope,
    private val networkMonitor: NetworkMonitor,
    private val wakeOnLan: WakeOnLan,
    private val backoff: BackoffPolicy,
) {
    private class Session(val device: TvDevice, val controller: TvController, val scope: CoroutineScope) {
        var loop: Job? = null
    }

    private val lock = Mutex()
    private var session: Session? = null
    private val retrySignal = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    private val _state = MutableStateFlow<ConnectionState>(ConnectionState.Disconnected)
    private val _device = MutableStateFlow<TvDevice?>(null)
    private val _controller = MutableStateFlow<TvController?>(null)

    /** Connection state of the selected TV as seen by the app (includes retry information). */
    val state: StateFlow<ConnectionState> = _state.asStateFlow()

    /** The selected TV, `null` when none. */
    val device: StateFlow<TvDevice?> = _device.asStateFlow()

    /**
     * Controller of the selected TV (a [CompositeTvController] when it has usable secondary protocols).
     * Only send commands while [state] is [ConnectionState.Connected].
     */
    val controller: StateFlow<TvController?> = _controller.asStateFlow()

    /**
     * Selects [device] and starts connecting to it. Re-selecting the same TV (same id, address and protocols)
     * keeps the existing session and just makes sure a connection is wanted.
     */
    suspend fun select(device: TvDevice) = lock.withLock {
        val current = session
        if (current != null && current.device.connectionKey() == device.connectionKey()) {
            _device.value = device
            startLoopLocked(current, alreadyConnected = false)
            return@withLock
        }
        closeSessionLocked()
        _device.value = device
        val created = createController(device)
        if (created == null) {
            _state.value = ConnectionState.Failed(TvError.Protocol("No adapter for ${device.protocol}"))
            return@withLock
        }
        val next = Session(device, created.first, created.second)
        session = next
        _controller.value = next.controller
        // Never let observers see the previous TV's state attributed to the new one.
        _state.value = ConnectionState.Connecting
        startLoopLocked(next, alreadyConnected = false)
    }

    /** (Re)starts connecting to the selected TV after [disconnect] or a non-retryable failure. */
    suspend fun connect() = lock.withLock {
        session?.let { startLoopLocked(it, alreadyConnected = false) }
    }

    /** Stops wanting a connection and closes it. The TV stays selected. */
    suspend fun disconnect() = lock.withLock {
        val current = session ?: return@withLock
        current.loop?.cancelAndJoin()
        current.loop = null
        current.controller.disconnectQuietly()
        _state.value = ConnectionState.Disconnected
    }

    /** Disconnects and forgets the selected TV. */
    suspend fun clearSelection() = lock.withLock {
        closeSessionLocked()
        _device.value = null
        _state.value = ConnectionState.Disconnected
    }

    /** Skips the current backoff wait and retries right away. No-op if no retry is pending. */
    fun retryNow() {
        retrySignal.tryEmit(Unit)
    }

    /**
     * Asks the TV to show its pairing code / prompt. Pauses the reconnect loop until [finishPairing] succeeds.
     *
     * @throws TvException when no TV is selected or the TV cannot start pairing.
     */
    suspend fun startPairing(): PairingMethod {
        val current = lock.withLock {
            val s = session ?: throw TvException(TvError.Unreachable, "No TV selected")
            s.loop?.cancelAndJoin()
            s.loop = null
            s
        }
        return current.controller.startPairing().also { _state.value = ConnectionState.PairingRequired(it) }
    }

    /**
     * Sends the code / PSK the user typed. On success the session is connected and kept alive as usual;
     * on failure the [TvException] is rethrown and [state] keeps asking for pairing.
     */
    suspend fun finishPairing(code: String) {
        val current = lock.withLock { session } ?: throw TvException(TvError.Unreachable, "No TV selected")
        current.controller.finishPairing(code)
        lock.withLock { if (session === current) startLoopLocked(current, alreadyConnected = true) }
    }

    /**
     * Turns the TV on: Wake-on-LAN when its MAC is known, plus the protocol's own power-on when connected.
     * Then (re)starts connecting.
     *
     * @throws TvException with [TvError.Unsupported] ([TvCapability.POWER_ON_OVER_NETWORK]) if neither is possible.
     */
    suspend fun powerOn() {
        val current = lock.withLock { session } ?: throw TvException(TvError.Unreachable, "No TV selected")
        // The latest selection carries a MAC learned after the session was created (re-select keeps the session).
        val target = _device.value?.takeIf { it.id == current.device.id } ?: current.device
        val mac = target.macAddress?.takeIf(WakeOnLan::isValidMac)
        val connected = state.value == ConnectionState.Connected
        if (mac == null && !connected) throw TvException(TvError.Unsupported(TvCapability.POWER_ON_OVER_NETWORK))
        if (mac != null) wakeOnLan.wake(mac, target.host)
        if (connected) current.controller.powerOn()
        connect()
        retryNow()
    }

    private fun startLoopLocked(s: Session, alreadyConnected: Boolean) {
        if (s.loop?.isActive == true) return
        s.loop = s.scope.launch { runLoop(s.controller, alreadyConnected) }
    }

    private suspend fun closeSessionLocked() {
        val current = session ?: return
        session = null
        _controller.value = null
        current.loop?.cancelAndJoin()
        current.controller.disconnectQuietly()
        current.scope.cancel()
    }

    private suspend fun runLoop(controller: TvController, alreadyConnected: Boolean) {
        var attempt = 0
        var connected = alreadyConnected
        while (true) {
            if (!connected) {
                if (!networkMonitor.isOnLocalNetwork.value) {
                    _state.value = ConnectionState.Failed(TvError.Unreachable, willRetry = true)
                    networkMonitor.isOnLocalNetwork.first { it }
                    attempt = 0
                }
                _state.value = ConnectionState.Connecting
                val error = tryConnect(controller)
                if (error != null) {
                    if (!handleFailure(controller, error)) return
                    waitBeforeRetry(backoff.delayFor(attempt++))
                    continue
                }
            }
            connected = false
            attempt = 0
            _state.value = ConnectionState.Connected
            val lost = awaitConnectionLoss(controller)
            controller.disconnectQuietly()
            if (lost is ConnectionState.PairingRequired) {
                _state.value = lost
                return
            }
            val error = (lost as ConnectionState.Failed).error
            if (!handleFailure(controller, error)) return
            waitBeforeRetry(backoff.delayFor(0))
        }
    }

    /** Publishes [error]; returns `true` when the loop should retry. */
    private fun handleFailure(controller: TvController, error: TvError): Boolean {
        _state.value = when {
            error == TvError.PairingRequired -> ConnectionState.PairingRequired(
                (controller.connectionState.value as? ConnectionState.PairingRequired)?.method
                    ?: PairingMethod.CODE_ON_TV,
            )
            error.isTransient -> ConnectionState.Failed(error, willRetry = true)
            else -> ConnectionState.Failed(error, willRetry = false)
        }
        return error.isTransient
    }

    private suspend fun tryConnect(controller: TvController): TvError? = try {
        controller.connect()
        null
    } catch (e: TvException) {
        e.error
    } catch (e: CancellationException) {
        currentCoroutineContext().ensureActive() // a leaked timeout from the adapter, not our cancellation
        TvError.Timeout
    } catch (e: Exception) {
        TvError.Protocol(e.message ?: e.javaClass.simpleName)
    }

    /** Suspends while connected; returns a [ConnectionState.Failed] or [ConnectionState.PairingRequired]. */
    private suspend fun awaitConnectionLoss(controller: TvController): ConnectionState = merge(
        controller.connectionState.mapNotNull { s ->
            when (s) {
                ConnectionState.Disconnected -> ConnectionState.Failed(TvError.Unreachable)
                is ConnectionState.Failed, is ConnectionState.PairingRequired -> s
                else -> null
            }
        },
        networkMonitor.isOnLocalNetwork.filter { !it }.map { ConnectionState.Failed(TvError.Unreachable) },
    ).first()

    /** Waits [delayMs], or less if [retryNow] is called or the local network comes back. */
    private suspend fun waitBeforeRetry(delayMs: Long) {
        withTimeoutOrNull(delayMs) { merge(retrySignal, networkRegained()).first() }
    }

    private fun networkRegained(): Flow<Unit> = flow {
        val network = networkMonitor.isOnLocalNetwork
        if (network.value) network.first { !it }
        network.first { it }
        emit(Unit)
    }

    private fun createController(device: TvDevice): Pair<TvController, CoroutineScope>? {
        val protocols = (listOf(device.protocol) + device.secondaryProtocols).distinct().filter { it in factories }
        if (protocols.isEmpty()) return null
        val sessionScope = CoroutineScope(scope.coroutineContext + SupervisorJob(scope.coroutineContext[Job]))
        val controllers = protocols.map { protocol ->
            val target = if (protocol == device.protocol) device
            else device.copy(protocol = protocol, port = null, secondaryProtocols = emptyList())
            factories.getValue(protocol).create(target)
        }
        val controller = controllers.singleOrNull()
            ?: CompositeTvController(controllers.first(), controllers.drop(1), sessionScope)
        return controller to sessionScope
    }

    private suspend fun TvController.disconnectQuietly() {
        try {
            disconnect()
        } catch (e: CancellationException) {
            currentCoroutineContext().ensureActive()
        } catch (_: Exception) {
            // Best effort: the socket may already be gone.
        }
    }

    private fun TvDevice.connectionKey() = listOf(id, host, protocol, port, secondaryProtocols)
}
