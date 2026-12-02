package app.remoto.discovery.mdns

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import androidx.annotation.RequiresApi
import app.remoto.discovery.DiscoveryRecord
import app.remoto.discovery.RecordSource
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.net.Inet4Address
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import kotlin.coroutines.resume

/**
 * mDNS / DNS-SD discovery via [NsdManager] for [MdnsServiceMapper.SERVICE_TYPES].
 *
 * Before API 34 NsdManager resolves one service at a time (`FAILURE_ALREADY_ACTIVE`), so resolves are
 * serialized and retried; on 34+ `registerServiceInfoCallback` is used, which resolves concurrently and
 * returns all host addresses.
 */
class NsdRecordSource @Inject constructor(@param:ApplicationContext private val context: Context) : RecordSource {

    override fun records(): Flow<DiscoveryRecord> = callbackFlow {
        val nsd = context.getSystemService(NsdManager::class.java)
        if (nsd == null) {
            close()
            return@callbackFlow
        }
        val resolver: Resolver = if (Build.VERSION.SDK_INT >= 34) CallbackResolver(nsd) else LegacyResolver(nsd)
        val listeners = MdnsServiceMapper.SERVICE_TYPES.map { type ->
            type to DiscoveryListener { found ->
                launch {
                    val resolved = withTimeoutOrNull(RESOLVE_TIMEOUT_MS) { resolver.resolve(found) } ?: return@launch
                    val service = resolved.toMdnsService(type) ?: return@launch
                    MdnsServiceMapper.toRecord(service)?.let { trySend(it) }
                }
            }
        }
        listeners.forEach { (type, listener) ->
            runCatching { nsd.discoverServices(type, NsdManager.PROTOCOL_DNS_SD, listener) }
                .onSuccess { listener.registered.set(true) }
        }
        awaitClose {
            // Stop every registered listener, even one whose onDiscoveryStarted has not arrived yet (a scan cancelled
            // within milliseconds), or the system keeps multicasting for it. A listener the system already dropped
            // makes stopServiceDiscovery throw, which is ignored.
            listeners.forEach { (_, listener) -> if (listener.registered.get()) runCatching { nsd.stopServiceDiscovery(listener) } }
            resolver.close()
        }
    }

    private class DiscoveryListener(private val onFound: (NsdServiceInfo) -> Unit) : NsdManager.DiscoveryListener {
        /** `discoverServices` accepted this listener and it was not dropped since. */
        val registered = AtomicBoolean(false)
        override fun onDiscoveryStarted(serviceType: String) = Unit
        override fun onDiscoveryStopped(serviceType: String) = registered.set(false)
        override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) = registered.set(false)
        override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
        override fun onServiceFound(serviceInfo: NsdServiceInfo) = onFound(serviceInfo)
        override fun onServiceLost(serviceInfo: NsdServiceInfo) = Unit
    }

    private interface Resolver {
        suspend fun resolve(info: NsdServiceInfo): NsdServiceInfo?
        fun close() = Unit
    }

    /** Pre-34: one resolve in flight at a time; retries while the framework is still busy. */
    @Suppress("DEPRECATION")
    private class LegacyResolver(private val nsd: NsdManager) : Resolver {
        private val mutex = Mutex()

        override suspend fun resolve(info: NsdServiceInfo): NsdServiceInfo? = mutex.withLock {
            repeat(MAX_BUSY_RETRIES) {
                when (val outcome = resolveOnce(info)) {
                    is Outcome.Resolved -> return@withLock outcome.info
                    Outcome.Busy -> delay(BUSY_RETRY_DELAY_MS)
                    Outcome.Failed -> return@withLock null
                }
            }
            null
        }

        private suspend fun resolveOnce(info: NsdServiceInfo): Outcome = suspendCancellableCoroutine { cont ->
            nsd.resolveService(
                info,
                object : NsdManager.ResolveListener {
                    override fun onServiceResolved(serviceInfo: NsdServiceInfo) {
                        if (cont.isActive) cont.resume(Outcome.Resolved(serviceInfo))
                    }

                    override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                        val outcome = if (errorCode == NsdManager.FAILURE_ALREADY_ACTIVE) Outcome.Busy else Outcome.Failed
                        if (cont.isActive) cont.resume(outcome)
                    }
                },
            )
        }

        private sealed interface Outcome {
            data class Resolved(val info: NsdServiceInfo) : Outcome
            data object Busy : Outcome
            data object Failed : Outcome
        }
    }

    /** API 34+: `registerServiceInfoCallback`, unregistered after the first update. */
    @RequiresApi(34)
    private class CallbackResolver(private val nsd: NsdManager) : Resolver {
        private val executor = Executors.newSingleThreadExecutor()

        override suspend fun resolve(info: NsdServiceInfo): NsdServiceInfo? = suspendCancellableCoroutine { cont ->
            val registered = AtomicBoolean(true)
            lateinit var callback: NsdManager.ServiceInfoCallback
            fun unregister() {
                if (registered.compareAndSet(true, false)) runCatching { nsd.unregisterServiceInfoCallback(callback) }
            }
            callback = object : NsdManager.ServiceInfoCallback {
                override fun onServiceInfoCallbackRegistrationFailed(errorCode: Int) {
                    registered.set(false)
                    if (cont.isActive) cont.resume(null)
                }

                override fun onServiceUpdated(serviceInfo: NsdServiceInfo) {
                    if (serviceInfo.hostAddresses.isEmpty()) return
                    unregister()
                    if (cont.isActive) cont.resume(serviceInfo)
                }

                override fun onServiceLost() = Unit
                override fun onServiceInfoCallbackUnregistered() = Unit
            }
            try {
                nsd.registerServiceInfoCallback(info, executor, callback)
            } catch (e: IllegalArgumentException) {
                registered.set(false)
                cont.resume(null)
                return@suspendCancellableCoroutine
            }
            cont.invokeOnCancellation { unregister() }
        }

        override fun close() = executor.shutdown()
    }

    private fun NsdServiceInfo.toMdnsService(type: String): MdnsService? {
        val address = if (Build.VERSION.SDK_INT >= 34) {
            hostAddresses.firstOrNull { it is Inet4Address } ?: hostAddresses.firstOrNull()
        } else {
            @Suppress("DEPRECATION")
            host
        } ?: return null
        val txt = attributes.orEmpty().mapValues { (_, value) -> value?.toString(Charsets.UTF_8).orEmpty() }
        return MdnsService(type, serviceName.orEmpty(), address.hostAddress ?: return null, port, txt)
    }

    private companion object {
        const val RESOLVE_TIMEOUT_MS = 5_000L
        const val MAX_BUSY_RETRIES = 5
        const val BUSY_RETRY_DELAY_MS = 200L
    }
}
