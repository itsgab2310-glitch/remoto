package app.remoto.core.connection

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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.withTimeout

/**
 * One TV reachable through several protocols (e.g. Sony Google TV: Android TV Remote v2 + Bravia REST).
 *
 * - [connectionState] and pairing follow the [primary]; secondaries are connected best-effort and their
 *   failures never fail [connect].
 * - Each operation goes to the first connected controller (primary first) that has the needed capability,
 *   falling back to the next one if it throws.
 * - [capabilities] is the union over connected controllers; [volume] / [powerState] come from whichever
 *   connected controller reports them (preferring ones declaring the matching capability).
 *
 * @param scope owns the derived [volume] / [powerState] flows; cancel it when the controller is discarded.
 */
class CompositeTvController(
    private val primary: TvController,
    private val secondaries: List<TvController>,
    scope: CoroutineScope,
    private val secondaryConnectTimeoutMs: Long = DEFAULT_SECONDARY_TIMEOUT_MS,
) : TvController {

    private val all = listOf(primary) + secondaries

    /**
     * The wrapped controllers, primary first, in preference order. Lets callers reach protocol-specific
     * extras (e.g. a Bravia controller's MAC lookup) that the [TvController] contract does not expose.
     */
    val controllers: List<TvController> get() = all

    override val device: TvDevice get() = primary.device

    /** Union over connected controllers; the primary's own set while nothing is connected. */
    override val capabilities: Set<TvCapability>
        get() = connected().ifEmpty { listOf(primary) }.flatMapTo(mutableSetOf()) { it.capabilities }

    override val connectionState: StateFlow<ConnectionState> get() = primary.connectionState

    override val volume: StateFlow<VolumeState?> =
        combine(all.map { c -> combine(c.connectionState, c.volume) { s, v -> c to v.takeIf { s == ConnectionState.Connected } } }) {
            pickPreferred(it.toList(), TvCapability.VOLUME_STATE) { v -> v != null }
        }.stateIn(scope, SharingStarted.Eagerly, null)

    override val powerState: StateFlow<PowerState> =
        combine(all.map { c -> combine(c.connectionState, c.powerState) { s, p -> c to p.takeIf { s == ConnectionState.Connected } } }) {
            pickPreferred(it.toList(), TvCapability.POWER_STATE) { p -> p != null && p != PowerState.UNKNOWN }
                ?: PowerState.UNKNOWN
        }.stateIn(scope, SharingStarted.Eagerly, PowerState.UNKNOWN)

    override suspend fun connect() = coroutineScope {
        val pending = secondaries.filterNot { it.isConnected }.map { async { connectQuietly(it) } }
        if (!primary.isConnected) primary.connect()
        pending.awaitAll()
        Unit
    }

    override suspend fun startPairing(): PairingMethod = primary.startPairing()

    override suspend fun finishPairing(code: String) {
        primary.finishPairing(code)
        coroutineScope { secondaries.filterNot { it.isConnected }.map { async { connectQuietly(it) } }.awaitAll() }
    }

    override suspend fun disconnect() {
        secondaries.forEach { secondary ->
            try {
                secondary.disconnect()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // A secondary failing to close cleanly must not affect the primary.
            }
        }
        primary.disconnect()
    }

    override suspend fun sendKey(key: RemoteKey, action: KeyAction) =
        delegate(TvCapability.KEYS) { it.sendKey(key, action) }

    override suspend fun sendText(text: String) = delegate(TvCapability.TEXT_INPUT) { it.sendText(text) }

    override suspend fun launchApp(app: KnownApp) = delegate(TvCapability.APP_LAUNCH) { it.launchApp(app) }

    override suspend fun setVolume(level: Int) = delegate(TvCapability.VOLUME_SET) { it.setVolume(level) }

    override suspend fun movePointer(dx: Int, dy: Int) = delegate(TvCapability.POINTER) { it.movePointer(dx, dy) }

    override suspend fun pointerClick() = delegate(TvCapability.POINTER) { it.pointerClick() }

    override suspend fun scroll(dx: Int, dy: Int) = delegate(TvCapability.POINTER) { it.scroll(dx, dy) }

    override suspend fun powerOn() {
        val viaNetwork = connected().any { TvCapability.POWER_ON_OVER_NETWORK in it.capabilities }
        if (viaNetwork) delegate(TvCapability.POWER_ON_OVER_NETWORK) { it.powerOn() }
        else delegate(TvCapability.KEYS) { it.powerOn() }
    }

    private val TvController.isConnected get() = connectionState.value == ConnectionState.Connected

    private fun connected() = all.filter { it.isConnected }

    private suspend fun delegate(capability: TvCapability, block: suspend (TvController) -> Unit) {
        val live = connected()
        if (live.isEmpty()) throw TvException(TvError.Unreachable, "Not connected")
        val candidates = live.filter { capability in it.capabilities }
        if (candidates.isEmpty()) throw TvException(TvError.Unsupported(capability))
        var lastError: TvException? = null
        for (candidate in candidates) {
            try {
                return block(candidate)
            } catch (e: TvException) {
                lastError = e
            }
        }
        throw checkNotNull(lastError)
    }

    private suspend fun connectQuietly(controller: TvController) {
        try {
            withTimeout(secondaryConnectTimeoutMs) { controller.connect() }
        } catch (e: CancellationException) {
            currentCoroutineContext().ensureActive() // only our own timeout is swallowed
        } catch (_: Exception) {
            // Secondary unavailable (needs its own pairing, port closed…): keep going with the primary.
        }
    }

    private fun <T> pickPreferred(
        values: List<Pair<TvController, T?>>,
        capability: TvCapability,
        isUseful: (T?) -> Boolean,
    ): T? {
        val useful = values.filter { isUseful(it.second) }
        return (useful.firstOrNull { capability in it.first.capabilities } ?: useful.firstOrNull())?.second
    }

    private companion object {
        const val DEFAULT_SECONDARY_TIMEOUT_MS = 5_000L
    }
}
