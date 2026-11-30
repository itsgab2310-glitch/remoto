package app.remoto.core.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.cash.turbine.test
import app.remoto.core.data.db.RemotoDatabase
import app.remoto.core.model.TvBrand
import app.remoto.core.model.TvDevice
import app.remoto.core.model.TvProtocol
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TvRepositoryTest {

    private lateinit var db: RemotoDatabase
    private lateinit var repository: TvRepository

    private val sony = TvDevice(
        id = "sony",
        name = "Bravia",
        host = "192.168.1.40",
        protocol = TvProtocol.ANDROID_TV_REMOTE_V2,
        brand = TvBrand.SONY,
        port = 6466,
        macAddress = "AA:BB:CC:DD:EE:FF",
        model = "XR-55A80L",
        iconKey = "living_room",
        secondaryProtocols = listOf(TvProtocol.SONY_BRAVIA),
        lastConnectedAt = null,
    )
    private val roku = TvDevice(id = "roku", name = "bedroom", host = "192.168.1.41", protocol = TvProtocol.ROKU_ECP)

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), RemotoDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repository = RoomTvRepository(db.tvDeviceDao())
    }

    @After
    fun tearDown() = db.close()

    @Test
    fun `round-trips every field`() = runTest {
        repository.upsert(sony)
        assertThat(repository.get("sony")).isEqualTo(sony)
        assertThat(repository.get("missing")).isNull()
    }

    @Test
    fun `upsert replaces an existing row`() = runTest {
        repository.upsert(sony)
        repository.upsert(sony.copy(host = "192.168.1.99", secondaryProtocols = emptyList()))
        val stored = repository.get("sony")!!
        assertThat(stored.host).isEqualTo("192.168.1.99")
        assertThat(stored.secondaryProtocols).isEmpty()
    }

    @Test
    fun `list is ordered by last connection then name`() = runTest {
        val apple = roku.copy(id = "a", name = "Attic")
        repository.upsert(sony)
        repository.upsert(roku)
        repository.upsert(apple)
        repository.devices.test {
            assertThat(awaitItem().map { it.id }).containsExactly("a", "roku", "sony").inOrder()
            repository.markConnected("sony", at = 1_000)
            assertThat(awaitItem().map { it.id }).containsExactly("sony", "a", "roku").inOrder()
            repository.markConnected("roku", at = 2_000)
            assertThat(awaitItem().map { it.id }).containsExactly("roku", "sony", "a").inOrder()
        }
    }

    @Test
    fun `rename, set icon, mark connected and delete`() = runTest {
        repository.upsert(sony)
        repository.rename("sony", "  Salotto ")
        repository.setIcon("sony", "bedroom")
        repository.markConnected("sony", at = 42)
        assertThat(repository.get("sony")).isEqualTo(sony.copy(name = "Salotto", iconKey = "bedroom", lastConnectedAt = 42))

        repository.observe("sony").test {
            assertThat(awaitItem()).isNotNull()
            repository.delete("sony")
            assertThat(awaitItem()).isNull()
        }
    }

    @Test(expected = IllegalArgumentException::class)
    fun `blank names are rejected`() = runTest {
        repository.rename("sony", " ")
    }
}
