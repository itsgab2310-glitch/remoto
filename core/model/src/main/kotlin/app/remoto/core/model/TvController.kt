package app.remoto.core.model

import kotlinx.coroutines.flow.StateFlow

/**
 * Protocol-agnostic TV control surface. Adding a brand = adding an implementation + a [TvControllerFactory].
 *
 * All suspend functions throw [TvException] on failure and are safe to call from any dispatcher
 * (implementations do their own IO switching). Implementations must be cheap to construct:
 * no IO happens before [connect].
 */
interface TvController {
    val device: TvDevice
    val capabilities: Set<TvCapability>
    val connectionState: StateFlow<ConnectionState>

    /** `null` when unknown or unsupported. */
    val volume: StateFlow<VolumeState?>
    val powerState: StateFlow<PowerState>

    /**
     * Opens the session. If the TV requires pairing, moves to [ConnectionState.PairingRequired]
     * and throws [TvException] with [TvError.PairingRequired].
     */
    suspend fun connect()

    /** Starts pairing (makes the TV show a code / prompt) and returns how the user must respond. */
    suspend fun startPairing(): PairingMethod

    /** Completes pairing with the code / PSK the user typed. On success the controller is connected. */
    suspend fun finishPairing(code: String)

    suspend fun disconnect()

    suspend fun sendKey(key: RemoteKey, action: KeyAction = KeyAction.PRESS)

    /** Types into the currently focused text field on the TV. */
    suspend fun sendText(text: String)

    suspend fun launchApp(app: KnownApp)

    suspend fun setVolume(level: Int) {
        throw TvException(TvError.Unsupported(TvCapability.VOLUME_SET))
    }

    /**
     * Moves the TV's mouse cursor by ([dx], [dy]) pixels, relative (positive = right / down). Needs
     * [TvCapability.POINTER]; callers should coalesce moves (some adapters are slow).
     */
    suspend fun movePointer(dx: Int, dy: Int) {
        throw TvException(TvError.Unsupported(TvCapability.POINTER))
    }

    /** Left click where the cursor is. Needs [TvCapability.POINTER]. */
    suspend fun pointerClick() {
        throw TvException(TvError.Unsupported(TvCapability.POINTER))
    }

    /** Scrolls the content under the cursor (positive [dy] = down). Needs [TvCapability.POINTER]. */
    suspend fun scroll(dx: Int, dy: Int) {
        throw TvException(TvError.Unsupported(TvCapability.POINTER))
    }

    /** Best-effort power on via the protocol itself (Wake-on-LAN is handled separately). */
    suspend fun powerOn() = sendKey(RemoteKey.POWER_ON)
}

/** Creates controllers for one protocol. Bound into a Hilt multibinding map keyed by [protocol]. */
interface TvControllerFactory {
    val protocol: TvProtocol
    fun create(device: TvDevice): TvController
}

/**
 * Small encrypted key/value store for per-device secrets (tokens, PSKs, client certificates).
 * Implemented in `core:data` on top of DataStore + Android Keystore; adapters receive it via constructor.
 */
interface CredentialStore {
    suspend fun get(scope: String, key: String): ByteArray?
    suspend fun put(scope: String, key: String, value: ByteArray)
    suspend fun remove(scope: String, key: String)

    /**
     * Removes every key stored under [scope] (e.g. a TV's secrets when the user forgets it).
     * The default throws [UnsupportedOperationException]: stores that can enumerate their keys override it.
     */
    suspend fun removeScope(scope: String) {
        throw UnsupportedOperationException("removeScope is not supported by ${this::class.simpleName}")
    }
}
