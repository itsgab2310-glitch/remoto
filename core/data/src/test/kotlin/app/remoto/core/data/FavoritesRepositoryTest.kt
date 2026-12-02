package app.remoto.core.data

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import app.remoto.core.data.favorites.FavoritesRepository
import app.remoto.core.model.Favorite
import app.remoto.core.model.KnownApp
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class FavoritesRepositoryTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val scopes = mutableListOf<CoroutineScope>()
    private val file by lazy { File(tmp.root, "settings.preferences_pb") }

    /** A fresh DataStore on the same file each time: simulates an app restart. */
    private fun repository(): FavoritesRepository {
        val scope = CoroutineScope(Dispatchers.IO + SupervisorJob()).also { scopes += it }
        return FavoritesRepository(PreferenceDataStoreFactory.create(scope = scope) { file })
    }

    @After
    fun tearDown() = scopes.forEach { it.cancel() }

    private val netflix = Favorite.App("a", KnownApp.NETFLIX)
    private val rai1 = Favorite.Channel("b", "Rai 1", "1")
    private val tg = Favorite.Channel("c", "TG", "48", sendOk = false)

    @Test
    fun `empty by default`() = runTest {
        assertThat(repository().favorites.first()).isEmpty()
    }

    @Test
    fun `add, move, remove`() = runTest {
        val repo = repository()
        repo.add(netflix)
        repo.add(rai1)
        repo.add(tg)
        repo.add(netflix) // duplicate id ignored
        assertThat(repo.current()).containsExactly(netflix, rai1, tg).inOrder()
        repo.move("c", -2)
        assertThat(repo.current()).containsExactly(tg, netflix, rai1).inOrder()
        repo.move("c", -5) // clamped
        assertThat(repo.current().first()).isEqualTo(tg)
        repo.move("b", +10)
        assertThat(repo.current().last()).isEqualTo(rai1)
        repo.remove("a")
        assertThat(repo.current()).containsExactly(tg, rai1).inOrder()
    }

    @Test
    fun `survives a restart`() = runTest {
        repository().apply {
            add(rai1)
            add(netflix)
        }
        scopes.forEach { it.cancel() }
        assertThat(repository().favorites.first()).containsExactly(rai1, netflix).inOrder()
    }

    @Test
    fun `grid is capped`() = runTest {
        val repo = repository()
        repo.replaceAll((1..60).map { Favorite.Channel("id$it", "Ch $it", "$it") })
        assertThat(repo.current()).hasSize(Favorite.MAX_FAVORITES)
        repo.add(netflix)
        assertThat(repo.current()).doesNotContain(netflix)
    }
}
