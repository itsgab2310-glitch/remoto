package app.remoto.core.connection

import kotlinx.coroutines.flow.StateFlow

/**
 * Reports whether the phone currently sits on a local network (Wi-Fi or Ethernet) where TVs can be reached.
 *
 * The Android implementation lives in `:discovery` (`AndroidNetworkMonitor`).
 */
interface NetworkMonitor {
    /** `true` while at least one Wi-Fi or Ethernet network is available. */
    val isOnLocalNetwork: StateFlow<Boolean>
}
