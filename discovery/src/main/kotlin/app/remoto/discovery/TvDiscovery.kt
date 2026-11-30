package app.remoto.discovery

import app.remoto.core.model.DiscoveredTv
import app.remoto.discovery.mdns.NsdRecordSource
import app.remoto.discovery.net.WifiMulticastScanLock
import app.remoto.discovery.ssdp.SsdpRecordSource
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

/** Finds TVs on the local network. */
interface TvDiscovery {
    /**
     * Cold flow that scans while collected and emits the growing, de-duplicated list of TVs (one entry per
     * host, starting with an empty list). Bound it with e.g. `take`, `timeout` or by cancelling the collector.
     */
    fun discover(): Flow<List<DiscoveredTv>>
}

/** [TvDiscovery] combining mDNS and SSDP, holding a [ScanLock] while scanning. */
class NetworkTvDiscovery(
    private val sources: List<RecordSource>,
    private val scanLock: ScanLock,
) : TvDiscovery {

    @Inject
    constructor(mdns: NsdRecordSource, ssdp: SsdpRecordSource, scanLock: WifiMulticastScanLock) :
        this(listOf(mdns, ssdp), scanLock)

    override fun discover(): Flow<List<DiscoveredTv>> = channelFlow {
        val records = MutableStateFlow<Set<DiscoveryRecord>>(emptySet())
        scanLock.acquire()
        try {
            sources.forEach { source ->
                launch {
                    source.records()
                        .catch { } // one failing source must not stop the others
                        .collect { record -> records.update { it + record } }
                }
            }
            records.map(DeviceMerger::merge).distinctUntilChanged().collect { send(it) }
        } finally {
            scanLock.release()
        }
    }
}
