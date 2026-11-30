package app.remoto.discovery

import kotlinx.coroutines.flow.Flow

/** One discovery mechanism (mDNS, SSDP…). The flow is cold and scans for as long as it is collected. */
fun interface RecordSource {
    fun records(): Flow<DiscoveryRecord>
}

/** Held while scanning (on Android: a Wi-Fi multicast lock, without which multicast replies are dropped). */
interface ScanLock {
    fun acquire()
    fun release()
}
