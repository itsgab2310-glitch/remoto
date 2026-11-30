package app.remoto.discovery.net

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import app.remoto.core.connection.NetworkMonitor
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * [NetworkMonitor] on [ConnectivityManager]: `true` while any Wi-Fi or Ethernet network is up, with or
 * without internet access (a TV-only LAN still counts). Registered for the app's lifetime.
 */
@Singleton
class AndroidNetworkMonitor @Inject constructor(@ApplicationContext context: Context) : NetworkMonitor {

    private val connectivity = context.getSystemService(ConnectivityManager::class.java)
    private val localNetworks = ConcurrentHashMap.newKeySet<Network>()
    private val state = MutableStateFlow(activeIsLocal())

    override val isOnLocalNetwork: StateFlow<Boolean> = state.asStateFlow()

    init {
        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .addTransportType(NetworkCapabilities.TRANSPORT_ETHERNET)
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()
        connectivity?.registerNetworkCallback(
            request,
            object : ConnectivityManager.NetworkCallback() {
                override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
                    if (capabilities.isLocal()) localNetworks.add(network) else localNetworks.remove(network)
                    publish()
                }

                override fun onLost(network: Network) {
                    localNetworks.remove(network)
                    publish()
                }
            },
        )
    }

    private fun publish() {
        state.value = localNetworks.isNotEmpty()
    }

    private fun activeIsLocal(): Boolean {
        val cm = connectivity ?: return false
        return cm.getNetworkCapabilities(cm.activeNetwork ?: return false)?.isLocal() == true
    }

    private fun NetworkCapabilities.isLocal() =
        hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
}
