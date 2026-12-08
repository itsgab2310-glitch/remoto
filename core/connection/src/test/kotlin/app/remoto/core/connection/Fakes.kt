package app.remoto.core.connection

import app.remoto.core.model.ConnectionState
import app.remoto.core.model.KeyAction
import app.remoto.core.model.KnownApp
import app.remoto.core.model.PairingMethod
import app.remoto.core.model.PowerState
import app.remoto.core.model.RemoteKey
import app.remoto.core.model.TvCapability
import app.remoto.core.model.TvController
import app.remoto.core.model.TvControllerFactory
import app.remoto.core.model.TvDevice
import app.remoto.core.model.TvError
import app.remoto.core.model.TvException
import app.remoto.core.model.TvProtocol
import app.remoto.core.model.VolumeState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.random.Random

/** Scriptable [TvController]: each [connect] consumes the next entry of [connectResults] (`null` = success). */
class FakeTvController(
    override val device: TvDevice,
    override val capabilities: Set<TvCapability> = setOf(TvCapability.KEYS),
    var pairingMethod: PairingMethod = PairingMethod.CODE_ON_TV,
) : TvController {
    val connectResults = ArrayDeque<TvError?>()
    var connectDelay: (suspend () -> Unit)? = null
    var connectCalls = 0
    var disconnectCalls = 0
    var commandError: TvError? = null
    var pairingCode = "1234"
    val keys = mutableListOf<RemoteKey>()
    val texts = mutableListOf<String>()
    val apps = mutableListOf<KnownApp>()
    val volumeSets = mutableListOf<Int>()
    var powerOnCalls = 0
    val pointer = mutableListOf<String>()

    override val connectionState = MutableStateFlow<ConnectionState>(ConnectionState.Disconnected)
    override val volume = MutableStateFlow<VolumeState?>(null)
    override val powerState = MutableStateFlow(PowerState.UNKNOWN)

    override suspend fun connect() {
        connectCalls++
        connectionState.value = ConnectionState.Connecting
        connectDelay?.invoke()
        when (val error = connectResults.removeFirstOrNull()) {
            null -> connectionState.value = ConnectionState.Connected
            TvError.PairingRequired -> {
                connectionState.value = ConnectionState.PairingRequired(pairingMethod)
                throw TvException(error)
            }
            else -> {
                connectionState.value = ConnectionState.Failed(error)
                throw TvException(error)
            }
        }
    }

    override suspend fun startPairing(): PairingMethod = pairingMethod

    override suspend fun finishPairing(code: String) {
        if (code != pairingCode) throw TvException(TvError.PairingRejected)
        connectionState.value = ConnectionState.Connected
    }

    override suspend fun disconnect() {
        disconnectCalls++
        connectionState.value = ConnectionState.Disconnected
    }

    private fun check() {
        commandError?.let { throw TvException(it) }
    }

    override suspend fun sendKey(key: RemoteKey, action: KeyAction) {
        check()
        keys += key
    }

    override suspend fun sendText(text: String) {
        check()
        texts += text
    }

    override suspend fun launchApp(app: KnownApp) {
        check()
        apps += app
    }

    override suspend fun setVolume(level: Int) {
        check()
        volumeSets += level
    }

    override suspend fun powerOn() {
        check()
        powerOnCalls++
    }

    override suspend fun movePointer(dx: Int, dy: Int) {
        if (TvCapability.POINTER !in capabilities) return super.movePointer(dx, dy)
        check()
        pointer += "move $dx $dy"
    }

    override suspend fun pointerClick() {
        if (TvCapability.POINTER !in capabilities) return super.pointerClick()
        check()
        pointer += "click"
    }

    override suspend fun scroll(dx: Int, dy: Int) {
        if (TvCapability.POINTER !in capabilities) return super.scroll(dx, dy)
        check()
        pointer += "scroll $dx $dy"
    }

    /** Simulates the TV dropping the connection. */
    fun drop(error: TvError = TvError.Unreachable) {
        connectionState.value = ConnectionState.Failed(error)
    }
}

/** Factory that hands out (and remembers) [FakeTvController]s, optionally pre-configured. */
class FakeFactory(
    override val protocol: TvProtocol,
    private val capabilities: Set<TvCapability> = setOf(TvCapability.KEYS),
    private val configure: FakeTvController.() -> Unit = {},
) : TvControllerFactory {
    val created = mutableListOf<FakeTvController>()
    val last get() = created.last()

    override fun create(device: TvDevice) = FakeTvController(device, capabilities).apply(configure).also { created += it }
}

class FakeNetworkMonitor(initial: Boolean = true) : NetworkMonitor {
    override val isOnLocalNetwork = MutableStateFlow(initial)
}

/** Deterministic policy without jitter: 1 s, 2 s, 4 s … capped at 30 s. */
fun noJitterBackoff() = BackoffPolicy(1_000, 30_000, 2.0, 0.0, Random(0))

fun device(
    protocol: TvProtocol = TvProtocol.ANDROID_TV_REMOTE_V2,
    secondary: List<TvProtocol> = emptyList(),
    mac: String? = null,
    id: String = "tv-1",
) = TvDevice(
    id = id,
    name = "Living room",
    host = "192.168.1.40",
    protocol = protocol,
    port = 6466,
    macAddress = mac,
    secondaryProtocols = secondary,
)
