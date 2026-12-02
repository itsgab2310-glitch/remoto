package app.remoto.protocol.androidtv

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
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.concurrent.atomic.AtomicReference

/**
 * [TvController] for Android TV / Google TV devices (e.g. Sony Bravia with Google TV) speaking the
 * Android TV Remote protocol v2 — the protocol of Google's own TV remote app.
 *
 * - Pairing (port 6467): the TV shows a 6-hex-digit code; the user types it in [finishPairing].
 *   The TV's certificate fingerprint is pinned at that point (trust on first use).
 * - Control (port 6466, or [TvDevice.port]): one long-lived TLS session; the TV pings every few
 *   seconds and reports power and volume changes, which feed [powerState] and [volume].
 *
 * Both channels authenticate with the app-wide client certificate. Instances are cheap: no IO
 * happens before [connect] / [startPairing]. Lifecycle calls are serialized; commands may be sent
 * concurrently from any dispatcher.
 */
class AndroidTvRemoteController internal constructor(
    override val device: TvDevice,
    private val identityStore: ClientIdentityStore,
    private val credentialStore: CredentialStore,
    private val config: AndroidTvRemoteConfig,
    private val ioDispatcher: CoroutineDispatcher,
) : TvController {

    override val capabilities: Set<TvCapability> = CAPABILITIES

    private val _connectionState = MutableStateFlow<ConnectionState>(ConnectionState.Disconnected)
    override val connectionState: StateFlow<ConnectionState> = _connectionState.asStateFlow()

    private val _volume = MutableStateFlow<VolumeState?>(null)
    override val volume: StateFlow<VolumeState?> = _volume.asStateFlow()

    private val _powerState = MutableStateFlow(PowerState.UNKNOWN)
    override val powerState: StateFlow<PowerState> = _powerState.asStateFlow()

    /** Owns the reader coroutines; sockets, not jobs, end sessions (blocking reads ignore cancellation). */
    private val scope = CoroutineScope(SupervisorJob() + ioDispatcher)
    private val lifecycle = Mutex()
    private val session = AtomicReference<RemoteSession?>(null)
    private var pairing: PairingSession? = null

    private val remotePort get() = device.port ?: config.remotePort
    private val deviceScope get() = CredentialKeys.deviceScope(device.id)

    private val sessionListener = object : RemoteSession.Listener {
        override fun onVolume(volume: VolumeState) {
            _volume.value = volume
        }

        override fun onPowerState(state: PowerState) {
            _powerState.value = state
        }

        override fun onFailure(session: RemoteSession, error: TvError) {
            if (this@AndroidTvRemoteController.session.compareAndSet(session, null)) {
                clearDeviceState()
                _connectionState.value = ConnectionState.Failed(error)
            }
        }
    }

    override suspend fun connect() = lifecycle.withLock {
        if (session.get() == null) openSession(repin = false)
    }

    override suspend fun startPairing(): PairingMethod = lifecycle.withLock {
        closePairing()
        val identity = loadIdentity()
        val newPairing = withContext(ioDispatcher) {
            val socket = try {
                TlsConnector(identity, config).open(device.host, config.pairingPort)
            } catch (e: IOException) {
                throw TvException(e.toTvError(TvError.Protocol("TLS handshake with the pairing service failed")), cause = e)
            }
            PairingSession(socket, config.clientName).also {
                try {
                    it.start()
                } catch (e: TvException) {
                    it.close()
                    throw e
                }
            }
        }
        pairing = newPairing
        _connectionState.value = ConnectionState.PairingRequired(PairingMethod.CODE_ON_TV)
        PairingMethod.CODE_ON_TV
    }

    /**
     * Sends the code shown on the TV, then connects. A mistyped code fails locally with
     * [TvError.PairingRejected] and can simply be retyped; if the TV itself rejects the code or the
     * pairing window closed, [startPairing] must be called again.
     */
    override suspend fun finishPairing(code: String) = lifecycle.withLock {
        val current = pairing ?: throw TvException(TvError.PairingRejected, "Pairing was not started")
        val secret = PairingSecret.compute(loadIdentity().publicKey, current.serverPublicKey, code)
        try {
            withContext(ioDispatcher) { current.sendSecret(secret) }
        } finally {
            closePairing()
        }
        // Pin the pairing channel's certificate now so a failed connect below still leaves us paired;
        // the connect then pins the control channel's certificate (normally the same one).
        credentialStore.put(deviceScope, CredentialKeys.SERVER_FINGERPRINT, current.serverFingerprint.encodeToByteArray())
        session.getAndSet(null)?.close()
        openSession(repin = true)
    }

    override suspend fun disconnect() = lifecycle.withLock {
        closePairing()
        session.getAndSet(null)?.close()
        clearDeviceState()
        _connectionState.value = ConnectionState.Disconnected
    }

    override suspend fun sendKey(key: RemoteKey, action: KeyAction) =
        requireSession().sendKey(key.androidKeyCode, action.direction)

    override suspend fun sendText(text: String) {
        if (text.isNotEmpty()) requireSession().sendText(text)
    }

    override suspend fun launchApp(app: KnownApp) = requireSession().launchAppLink(app.deepLink)

    override suspend fun setVolume(level: Int) = requireSession().setVolume(level)

    /** Must hold [lifecycle]. */
    private suspend fun openSession(repin: Boolean) {
        _connectionState.value = ConnectionState.Connecting
        val identity = loadIdentity()
        val pinned = credentialStore.get(deviceScope, CredentialKeys.SERVER_FINGERPRINT)?.decodeToString()
        if (pinned == null && !repin) failConnect(TvError.PairingRequired, "Not paired")

        val newSession = withContext(ioDispatcher) {
            val socket = try {
                TlsConnector(identity, config).open(device.host, remotePort)
            } catch (e: IOException) {
                failConnect(e.toTvError(TvError.PairingRequired), "Connecting to the TV failed", e)
            }
            RemoteSession(socket, config.idleTimeout, ioDispatcher, sessionListener)
        }
        if (!repin && newSession.serverFingerprint != pinned) {
            newSession.close()
            failConnect(TvError.PairingRequired, "TV certificate changed")
        }
        session.set(newSession)
        newSession.start(scope)
        try {
            newSession.awaitStarted(config.handshakeTimeout)
        } catch (e: TvException) {
            session.compareAndSet(newSession, null)
            clearDeviceState()
            failConnect(e.error, e.message, e)
        }
        if (repin) {
            credentialStore.put(deviceScope, CredentialKeys.SERVER_FINGERPRINT, newSession.serverFingerprint.encodeToByteArray())
        }
        // The session may already have died again; its failure state then wins.
        if (session.get() === newSession) _connectionState.value = ConnectionState.Connected
    }

    private fun failConnect(error: TvError, message: String?, cause: Throwable? = null): Nothing {
        _connectionState.value = if (error == TvError.PairingRequired) {
            ConnectionState.PairingRequired(PairingMethod.CODE_ON_TV)
        } else {
            ConnectionState.Failed(error)
        }
        throw TvException(error, message, cause)
    }

    // First use generates an RSA key pair and a BouncyCastle certificate (hundreds of ms): never on the caller's
    // (possibly main) dispatcher.
    private suspend fun loadIdentity(): ClientIdentity = try {
        withContext(ioDispatcher) { identityStore.getOrCreate() }
    } catch (e: TvException) {
        throw e
    } catch (e: Exception) {
        throw TvException(TvError.Protocol("Client certificate unavailable"), cause = e)
    }

    private fun requireSession(): RemoteSession =
        session.get() ?: throw TvException(TvError.Unreachable, "Not connected")

    private fun closePairing() {
        pairing?.close()
        pairing = null
    }

    private fun clearDeviceState() {
        _volume.value = null
        _powerState.value = PowerState.UNKNOWN
    }

    private companion object {
        val CAPABILITIES = setOf(
            TvCapability.KEYS,
            TvCapability.TEXT_INPUT,
            TvCapability.APP_LAUNCH,
            TvCapability.VOLUME_SET,
            TvCapability.VOLUME_STATE,
            TvCapability.POWER_STATE,
        )
    }
}
