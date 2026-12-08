package app.remoto.testing

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import app.remoto.core.connection.BackoffPolicy
import app.remoto.core.connection.NetworkMonitor
import app.remoto.core.connection.TvSessionManager
import app.remoto.core.connection.WakeOnLan
import app.remoto.core.data.TvRepository
import app.remoto.core.data.settings.SettingsRepository
import app.remoto.core.model.ConnectionState
import app.remoto.core.model.CredentialStore
import app.remoto.core.model.DiscoveredTv
import app.remoto.core.model.DiscoverySource
import app.remoto.core.model.KeyAction
import app.remoto.core.model.KnownApp
import app.remoto.core.model.PairingMethod
import app.remoto.core.model.PowerState
import app.remoto.core.model.RemoteKey
import app.remoto.core.model.TvBrand
import app.remoto.core.model.TvCapability
import app.remoto.core.model.TvController
import app.remoto.core.model.TvControllerFactory
import app.remoto.core.model.TvDevice
import app.remoto.core.model.TvError
import app.remoto.core.model.TvException
import app.remoto.core.model.TvProtocol
import app.remoto.core.model.VolumeState
import app.remoto.discovery.TvDiscovery
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlin.random.Random

/** Scriptable [TvController] (same contract as the one in `core:connection` tests). */
class FakeTvController(
    override val device: TvDevice,
    override val capabilities: Set<TvCapability>,
) : TvController {
    val connectResults = ArrayDeque<TvError?>()
    var pairingMethod = PairingMethod.CODE_ON_TV
    var pairingCode = "A1B2C3"
    /** Error thrown by finishPairing whatever the code (e.g. Unreachable). */
    var finishPairingError: TvError? = null
    var commandError: TvError? = null
    val keys = mutableListOf<Pair<RemoteKey, KeyAction>>()
    val texts = mutableListOf<String>()
    val apps = mutableListOf<KnownApp>()
    val volumeSets = mutableListOf<Int>()
    var startPairingCalls = 0
    var powerOnCalls = 0
    /** Virtual time [connect] takes before answering (a slow or silent TV). */
    var connectDelayMs = 0L

    override val connectionState = MutableStateFlow<ConnectionState>(ConnectionState.Disconnected)
    override val volume = MutableStateFlow<VolumeState?>(null)
    override val powerState = MutableStateFlow(PowerState.UNKNOWN)

    override suspend fun connect() {
        connectionState.value = ConnectionState.Connecting
        if (connectDelayMs > 0) kotlinx.coroutines.delay(connectDelayMs)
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

    override suspend fun startPairing(): PairingMethod {
        startPairingCalls++
        return pairingMethod
    }

    override suspend fun finishPairing(code: String) {
        finishPairingError?.let { throw TvException(it) }
        if (code != pairingCode) throw TvException(TvError.PairingRejected)
        connectionState.value = ConnectionState.Connected
    }

    override suspend fun disconnect() {
        connectionState.value = ConnectionState.Disconnected
    }

    private fun check() {
        commandError?.let { throw TvException(it) }
    }

    override suspend fun sendKey(key: RemoteKey, action: KeyAction) {
        check()
        keys += key to action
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

    /** Pointer calls as "move dx dy" / "scroll dx dy" / "click" (only with [TvCapability.POINTER]). */
    val pointer = mutableListOf<String>()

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
}

class FakeFactory(
    override val protocol: TvProtocol,
    private val capabilities: Set<TvCapability> = setOf(TvCapability.KEYS, TvCapability.TEXT_INPUT, TvCapability.APP_LAUNCH),
    private val configure: FakeTvController.() -> Unit = {},
) : TvControllerFactory {
    val created = mutableListOf<FakeTvController>()
    val last get() = created.last()

    override fun create(device: TvDevice) = FakeTvController(device, capabilities).apply(configure).also { created += it }
}

class FakeNetworkMonitor(initial: Boolean = true) : NetworkMonitor {
    override val isOnLocalNetwork = MutableStateFlow(initial)
}

class FakeTvRepository(initial: List<TvDevice> = emptyList()) : TvRepository {
    val state = MutableStateFlow(initial)
    val connectedMarks = mutableListOf<String>()

    override val devices: Flow<List<TvDevice>> = state
    override fun observe(id: String): Flow<TvDevice?> = state.map { list -> list.firstOrNull { it.id == id } }
    override suspend fun get(id: String): TvDevice? = state.value.firstOrNull { it.id == id }
    override suspend fun upsert(device: TvDevice) {
        state.value = state.value.filterNot { it.id == device.id } + device
    }
    override suspend fun delete(id: String) {
        state.value = state.value.filterNot { it.id == id }
    }
    override suspend fun rename(id: String, name: String) = edit(id) { it.copy(name = name) }
    override suspend fun setIcon(id: String, iconKey: String) = edit(id) { it.copy(iconKey = iconKey) }
    override suspend fun markConnected(id: String, at: Long) {
        connectedMarks += id
        edit(id) { it.copy(lastConnectedAt = at) }
    }

    private fun edit(id: String, change: (TvDevice) -> TvDevice) {
        state.value = state.value.map { if (it.id == id) change(it) else it }
    }
}

class FakeCredentialStore : CredentialStore {
    val removedScopes = mutableListOf<String>()
    override suspend fun get(scope: String, key: String): ByteArray? = null
    override suspend fun put(scope: String, key: String, value: ByteArray) = Unit
    override suspend fun remove(scope: String, key: String) = Unit
    override suspend fun removeScope(scope: String) {
        removedScopes += scope
    }
}

/** Discovery driven by the test through [emit]; [isActive] tells whether someone is scanning. */
class FakeDiscovery : TvDiscovery {
    private val results = MutableSharedFlow<List<DiscoveredTv>>(replay = 1)
    var isActive = false
        private set

    fun emit(tvs: List<DiscoveredTv>) {
        results.tryEmit(tvs)
    }

    override fun discover(): Flow<List<DiscoveredTv>> =
        results.onStart { isActive = true; emit(emptyList()) }.onCompletion { isActive = false }
}

/** In-memory Preferences DataStore. */
class FakePreferencesDataStore : DataStore<Preferences> {
    private val state = MutableStateFlow(emptyPreferences())
    override val data: Flow<Preferences> = state
    override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
        transform(state.value).also { state.value = it }
}

fun fakeSettings() = SettingsRepository(FakePreferencesDataStore())

/** Real [TvSessionManager] on fakes; its loops run in [TestScope.backgroundScope]. */
@OptIn(ExperimentalCoroutinesApi::class)
fun TestScope.sessionManager(
    vararg factories: FakeFactory,
    network: NetworkMonitor = FakeNetworkMonitor(),
    wolPackets: MutableList<String> = mutableListOf(),
) = TvSessionManager(
    factories = factories.associateBy { it.protocol },
    scope = backgroundScope,
    networkMonitor = network,
    wakeOnLan = WakeOnLan({ _, address, port -> wolPackets += "$address:$port" }, { emptyList() }, UnconfinedTestDispatcher(testScheduler)),
    backoff = BackoffPolicy(1_000, 30_000, 2.0, 0.0, Random(0)),
)

fun tvDevice(
    id: String = "tv-1",
    host: String = "192.168.1.40",
    protocol: TvProtocol = TvProtocol.ANDROID_TV_REMOTE_V2,
    mac: String? = null,
) = TvDevice(id = id, name = "Soggiorno", host = host, protocol = protocol, brand = TvBrand.SONY, macAddress = mac)

fun discoveredTv(host: String = "192.168.1.50", name: String = "BRAVIA XR") = DiscoveredTv(
    name = name,
    host = host,
    protocol = TvProtocol.ANDROID_TV_REMOTE_V2,
    brand = TvBrand.SONY,
    port = 6466,
    model = "XR-55A80L",
    source = DiscoverySource.MDNS,
    secondaryProtocols = listOf(TvProtocol.SONY_BRAVIA),
)

/** In-memory [app.remoto.core.data.macro.MacroRepository]. */
class FakeMacroRepository(initial: List<app.remoto.core.model.Macro> = emptyList()) : app.remoto.core.data.macro.MacroRepository {
    val state = MutableStateFlow(initial)
    override val macros: Flow<List<app.remoto.core.model.Macro>> = state
    override fun observe(id: String) = state.map { list -> list.firstOrNull { it.id == id } }
    override suspend fun get(id: String) = state.value.firstOrNull { it.id == id }
    override suspend fun getAll() = state.value
    override suspend fun save(macro: app.remoto.core.model.Macro) {
        val list = state.value
        state.value = if (list.any { it.id == macro.id }) list.map { if (it.id == macro.id) macro else it } else list + macro
    }
    override suspend fun delete(id: String) {
        state.value = state.value.filterNot { it.id == id }
    }
    override suspend fun reorder(ids: List<String>) {
        state.value = ids.mapNotNull { id -> state.value.firstOrNull { it.id == id } }
    }
    override suspend fun replaceAll(macros: List<app.remoto.core.model.Macro>) {
        state.value = macros
    }
}

/** Records sleep timer scheduling instead of using WorkManager. */
class FakeSleepScheduler : app.remoto.feature.sleep.SleepTimerScheduler {
    val scheduled = mutableListOf<Pair<String, app.remoto.feature.sleep.SleepTimerPlan>>()
    var cancels = 0
    override fun schedule(deviceId: String, plan: app.remoto.feature.sleep.SleepTimerPlan) {
        scheduled += deviceId to plan
    }
    override fun cancel() {
        cancels++
    }
}

/** Real [app.remoto.feature.macros.MacroRunner] on fakes, running in [TestScope.backgroundScope] (virtual time). */
fun TestScope.macroRunner(
    manager: TvSessionManager,
    macros: app.remoto.core.data.macro.MacroRepository,
    tvRepository: TvRepository,
    settings: SettingsRepository = fakeSettings(),
    timing: app.remoto.feature.macros.MacroTiming = app.remoto.feature.macros.MacroTiming(),
) = app.remoto.feature.macros.MacroRunner(
    manager,
    macros,
    tvRepository,
    settings,
    app.remoto.feature.remote.ConnectionKeepAlive(manager, backgroundScope),
    backgroundScope,
    timing,
)

/** [app.remoto.feature.homedetect.HomeTvDetector] answering from fixed fakes. */
fun homeTvDetector(
    tvRepository: TvRepository,
    reachable: Set<String> = emptySet(),
    network: String? = "net-a",
    dataStore: FakePreferencesDataStore = FakePreferencesDataStore(),
) = app.remoto.feature.homedetect.HomeTvDetector(
    tvRepository,
    app.remoto.core.data.network.NetworkMemory(dataStore),
    { network },
    { devices, _ -> devices.map { it.id }.filter { it in reachable }.toSet() },
    // Inline: no real IO thread, so nothing resumes on Dispatchers.Main after a test has reset it.
    kotlinx.coroutines.Dispatchers.Unconfined,
)

/** [app.remoto.feature.remote.RemoteViewModel] for [deviceId] wired to fakes; extra collaborators are fresh fakes. */
fun TestScope.remoteViewModel(
    manager: TvSessionManager,
    repository: FakeTvRepository,
    network: FakeNetworkMonitor,
    settings: SettingsRepository,
    router: app.remoto.core.input.VolumeKeyRouter,
    deviceId: String = "tv-1",
    macros: FakeMacroRepository = FakeMacroRepository(),
    detector: app.remoto.feature.homedetect.HomeTvDetector = homeTvDetector(repository),
    sleepScheduler: FakeSleepScheduler = FakeSleepScheduler(),
    dataStore: FakePreferencesDataStore = FakePreferencesDataStore(),
    touchpadModes: app.remoto.feature.remote.TouchpadModeMemory = app.remoto.feature.remote.TouchpadModeMemory(),
) = app.remoto.feature.remote.RemoteViewModel(
    androidx.lifecycle.SavedStateHandle(mapOf("deviceId" to deviceId)),
    repository,
    manager,
    network,
    settings,
    app.remoto.feature.remote.ConnectionKeepAlive(manager, backgroundScope),
    router,
    macros,
    macroRunner(manager, macros, repository, settings),
    app.remoto.core.data.favorites.FavoritesRepository(dataStore),
    app.remoto.feature.sleep.SleepTimer(app.remoto.core.data.sleep.SleepTimerStore(dataStore), sleepScheduler),
    detector,
    touchpadModes,
)

/** [app.remoto.feature.devices.ForgetTvs] on fakes. */
fun TestScope.forgetTvs(
    repository: TvRepository,
    credentials: FakeCredentialStore,
    settings: app.remoto.core.data.settings.SettingsRepository,
    macros: FakeMacroRepository = FakeMacroRepository(),
    networkMemory: app.remoto.core.data.network.NetworkMemory = app.remoto.core.data.network.NetworkMemory(FakePreferencesDataStore()),
    sleepTimer: app.remoto.feature.sleep.SleepTimer = app.remoto.feature.sleep.SleepTimer(
        app.remoto.core.data.sleep.SleepTimerStore(FakePreferencesDataStore()),
        FakeSleepScheduler(),
    ),
    manager: TvSessionManager = sessionManager(FakeFactory(TvProtocol.ANDROID_TV_REMOTE_V2)),
) = app.remoto.feature.devices.ForgetTvs(repository, credentials, manager, settings, networkMemory, macros, sleepTimer)
