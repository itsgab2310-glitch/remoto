package app.remoto.feature.macros

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.remoto.core.data.TvRepository
import app.remoto.core.data.macro.MacroRepository
import app.remoto.core.model.Macro
import app.remoto.core.model.TvDevice
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * @property tvs saved TVs, to name each scene's target.
 * @property loaded `false` until the first database read (avoids flashing the empty state).
 */
data class MacroListUiState(
    val macros: List<Macro> = emptyList(),
    val run: MacroRunState = MacroRunState.Idle,
    val tvs: List<TvDevice> = emptyList(),
    val loaded: Boolean = false,
)

/** Scene list: run, add from a template, reorder, delete. */
@HiltViewModel
class MacroListViewModel @Inject constructor(
    private val repository: MacroRepository,
    private val runner: MacroRunner,
    tvRepository: TvRepository,
) : ViewModel() {

    val uiState: StateFlow<MacroListUiState> =
        combine(repository.macros, runner.state, tvRepository.devices) { macros, run, tvs -> MacroListUiState(macros, run, tvs, loaded = true) }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), MacroListUiState())

    fun run(id: String) {
        runner.runById(id)
    }

    fun stop() = runner.cancel()

    /** Adds [template] named [name] (its localized name) at the end of the list. */
    fun addTemplate(template: MacroTemplate, name: String) {
        viewModelScope.launch { repository.save(template.toMacro(name)) }
    }

    fun delete(id: String) {
        viewModelScope.launch { repository.delete(id) }
    }

    /** Moves the scene [id] by [offset] positions. */
    fun move(id: String, offset: Int) {
        viewModelScope.launch {
            val ids = uiState.value.macros.map { it.id }.toMutableList()
            val from = ids.indexOf(id)
            if (from < 0) return@launch
            val to = (from + offset).coerceIn(0, ids.lastIndex)
            if (to == from) return@launch
            ids.add(to, ids.removeAt(from))
            repository.reorder(ids)
        }
    }
}
