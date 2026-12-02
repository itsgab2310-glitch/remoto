package app.remoto.core.data

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.remoto.core.data.db.RemotoDatabase
import app.remoto.core.data.macro.RoomMacroRepository
import app.remoto.core.model.KnownApp
import app.remoto.core.model.Macro
import app.remoto.core.model.MacroStep
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MacroRepositoryTest {

    private lateinit var db: RemotoDatabase
    private lateinit var repository: RoomMacroRepository

    private val movie = Macro("m1", "Serata film", "movie", null, listOf(MacroStep.PowerOn, MacroStep.LaunchApp(KnownApp.NETFLIX)))
    private val night = Macro("m2", "Buonanotte", "night", "tv-1", listOf(MacroStep.PowerOff))

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext<Context>(), RemotoDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repository = RoomMacroRepository(db.macroDao())
    }

    @After
    fun tearDown() = db.close()

    @Test
    fun `save appends and keeps steps`() = runTest {
        repository.save(movie)
        repository.save(night)
        assertThat(repository.macros.first()).containsExactly(movie, night).inOrder()
        assertThat(repository.get("m1")).isEqualTo(movie)
    }

    @Test
    fun `update keeps position`() = runTest {
        repository.save(movie)
        repository.save(night)
        repository.save(movie.copy(name = "  Cinema  "))
        assertThat(repository.getAll().map { it.name }).containsExactly("Cinema", "Buonanotte").inOrder()
    }

    @Test
    fun `reorder and delete`() = runTest {
        repository.save(movie)
        repository.save(night)
        repository.reorder(listOf("m2", "m1"))
        assertThat(repository.getAll().map { it.id }).containsExactly("m2", "m1").inOrder()
        repository.delete("m2")
        assertThat(repository.getAll().map { it.id }).containsExactly("m1")
    }

    @Test
    fun `replace all`() = runTest {
        repository.save(movie)
        repository.replaceAll(listOf(night))
        assertThat(repository.getAll()).containsExactly(night)
    }
}
