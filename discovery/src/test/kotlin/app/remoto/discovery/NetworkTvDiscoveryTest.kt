package app.remoto.discovery

import app.cash.turbine.test
import app.remoto.core.model.DiscoverySource
import app.remoto.core.model.TvProtocol
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.runTest
import org.junit.Test

class NetworkTvDiscoveryTest {

    private class CountingLock : ScanLock {
        var held = 0
        override fun acquire() { held++ }
        override fun release() { held-- }
    }

    @Test
    fun `merges sources incrementally and releases the lock on cancel`() = runTest {
        val mdns = MutableSharedFlow<DiscoveryRecord>()
        val ssdp = MutableSharedFlow<DiscoveryRecord>()
        val lock = CountingLock()
        val discovery = NetworkTvDiscovery(listOf(RecordSource { mdns }, RecordSource { ssdp }), lock)

        discovery.discover().test {
            assertThat(awaitItem()).isEmpty()
            assertThat(lock.held).isEqualTo(1)

            ssdp.emit(DiscoveryRecord("192.168.1.40", TvProtocol.SONY_BRAVIA, DiscoverySource.SSDP))
            assertThat(awaitItem().single().protocol).isEqualTo(TvProtocol.SONY_BRAVIA)

            mdns.emit(DiscoveryRecord("192.168.1.40", TvProtocol.ANDROID_TV_REMOTE_V2, DiscoverySource.MDNS, port = 6466, name = "BRAVIA"))
            val merged = awaitItem().single()
            assertThat(merged.protocol).isEqualTo(TvProtocol.ANDROID_TV_REMOTE_V2)
            assertThat(merged.secondaryProtocols).containsExactly(TvProtocol.SONY_BRAVIA)

            // Same record again: de-duplicated, no emission.
            ssdp.emit(DiscoveryRecord("192.168.1.40", TvProtocol.SONY_BRAVIA, DiscoverySource.SSDP))
            expectNoEvents()
            cancelAndIgnoreRemainingEvents()
        }
        assertThat(lock.held).isEqualTo(0)
    }

    @Test
    fun `a failing source does not stop the others`() = runTest {
        val lock = CountingLock()
        val broken = RecordSource { flow { throw IllegalStateException("NsdManager unavailable") } }
        val working = RecordSource {
            flow {
                emit(DiscoveryRecord("10.0.0.7", TvProtocol.ROKU_ECP, DiscoverySource.SSDP))
                awaitCancellation()
            }
        }
        NetworkTvDiscovery(listOf(broken, working), lock).discover().test {
            assertThat(awaitItem()).isEmpty()
            assertThat(awaitItem().single().host).isEqualTo("10.0.0.7")
            cancelAndIgnoreRemainingEvents()
        }
    }
}
