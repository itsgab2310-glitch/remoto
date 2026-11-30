package app.remoto.discovery.net

import android.content.Context
import android.net.wifi.WifiManager
import app.remoto.discovery.ScanLock
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/** Reference-counted [WifiManager.MulticastLock], so concurrent scans share one lock. */
@Singleton
class WifiMulticastScanLock @Inject constructor(@ApplicationContext context: Context) : ScanLock {
    private val lock: WifiManager.MulticastLock? =
        context.applicationContext.getSystemService(WifiManager::class.java)
            ?.createMulticastLock(TAG)
            ?.apply { setReferenceCounted(true) }

    override fun acquire() {
        runCatching { lock?.acquire() }
    }

    override fun release() {
        runCatching { if (lock?.isHeld == true) lock.release() }
    }

    private companion object {
        const val TAG = "remoto-discovery"
    }
}
