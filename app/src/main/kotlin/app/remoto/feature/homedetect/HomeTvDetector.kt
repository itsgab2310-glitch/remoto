package app.remoto.feature.homedetect

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import app.remoto.core.data.TvRepository
import app.remoto.core.data.network.NetworkMemory
import app.remoto.core.model.TvDevice
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/** Tells which TVs answer on the network right now. */
fun interface ReachabilityProbe {
    /** Ids of [devices] that accepted a TCP connection within [timeoutMs] (all probed in parallel). */
    suspend fun reachable(devices: List<TvDevice>, timeoutMs: Long): Set<String>
}

/** [ReachabilityProbe] opening a TCP connection to each TV's control port. */
class TcpReachabilityProbe @Inject constructor() : ReachabilityProbe {
    override suspend fun reachable(devices: List<TvDevice>, timeoutMs: Long): Set<String> {
        val found = ConcurrentHashMap.newKeySet<String>()
        withTimeoutOrNull(timeoutMs) {
            coroutineScope {
                devices.map { device ->
                    async(Dispatchers.IO) {
                        val ok = runCatching {
                            Socket().use { it.connect(InetSocketAddress(device.host, HomeTvSelector.probePort(device)), timeoutMs.toInt()) }
                        }.isSuccess
                        if (ok) found += device.id
                    }
                }.awaitAll()
            }
        }
        return found.toSet()
    }
}

/** Fingerprint of the current local network (see [HomeTvSelector.fingerprint]), `null` when not on one. */
fun interface NetworkFingerprintProvider {
    fun current(): String?
}

/** Reads the active network's IPv4 address, prefix and default gateway: no location permission needed. */
class AndroidNetworkFingerprint @Inject constructor(@param:ApplicationContext private val context: Context) : NetworkFingerprintProvider {
    override fun current(): String? = runCatching {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return null
        val props: LinkProperties = cm.getLinkProperties(cm.activeNetwork) ?: return null
        val link = props.linkAddresses.firstOrNull { it.address is Inet4Address } ?: return null
        val gateway = props.routes.firstOrNull { it.isDefaultRoute && it.gateway is Inet4Address }?.gateway?.hostAddress
        HomeTvSelector.fingerprint(link.address.hostAddress.orEmpty(), link.prefixLength, gateway)
    }.getOrNull()
}

/**
 * "Auto-detect home TV": when the selected TV does not answer but another saved TV is on the current network, offers
 * to switch to it. Also remembers on which network each TV was last seen, to prefer the TVs of the current home.
 *
 * Checks at most once per app start and again whenever the network fingerprint changes.
 */
@Singleton
class HomeTvDetector internal constructor(
    private val tvRepository: TvRepository,
    private val memory: NetworkMemory,
    private val fingerprint: NetworkFingerprintProvider,
    private val probe: ReachabilityProbe,
    /** Where the blocking network fingerprint is read; injectable so tests stay on virtual time. */
    private val ioDispatcher: CoroutineDispatcher,
) {
    @Inject
    constructor(
        tvRepository: TvRepository,
        memory: NetworkMemory,
        fingerprint: NetworkFingerprintProvider,
        probe: ReachabilityProbe,
    ) : this(tvRepository, memory, fingerprint, probe, Dispatchers.IO)

    private var checkedOnce = false
    private var lastNetwork: String? = null

    /** `true` when a check is due (first time, or the network changed since the last one). */
    @Synchronized
    fun shouldCheck(): Boolean {
        val network = fingerprint.current()
        val due = !checkedOnce || network != lastNetwork
        checkedOnce = true
        lastNetwork = network
        return due
    }

    /** A better saved TV to switch to from [selectedId], or `null` to stay. Takes at most [PROBE_BUDGET_MS]. */
    suspend fun findBetterTv(selectedId: String): TvDevice? {
        val saved = tvRepository.devices.first()
        if (saved.size < 2) return null
        val network = withContext(ioDispatcher) { fingerprint.current() }
        val lastSeen = memory.current()
        val candidates = HomeTvSelector.probeOrder(selectedId, saved, network, lastSeen)
        val reachable = probe.reachable(candidates, PROBE_BUDGET_MS)
        return HomeTvSelector.choose(selectedId, saved, reachable, network, lastSeen)
    }

    /** Records that [deviceId] is reachable from the current network. */
    suspend fun rememberNetwork(deviceId: String) {
        val network = withContext(ioDispatcher) { fingerprint.current() } ?: return
        memory.remember(deviceId, network)
    }

    companion object {
        /** Whole probe, all TVs in parallel. */
        const val PROBE_BUDGET_MS = 1_500L
    }
}
