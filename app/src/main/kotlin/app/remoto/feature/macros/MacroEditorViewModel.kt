package app.remoto.feature.macros

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.remoto.core.data.TvRepository
import app.remoto.core.data.macro.MacroRepository
import app.remoto.core.model.Macro
import app.remoto.core.model.MacroStep
import app.remoto.core.model.TvDevice
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID
import javax.inject.Inject

/** The scene being edited. */
data class MacroDraft(
    val id: String,
    val name: String = "",
    val iconKey: String = Macro.DEFAULT_ICON,
    val deviceId: String? = null,
    val steps: List<MacroStep> = emptyList(),
) {
    fun toMacro() = Macro(id = id, name = name.trim(), iconKey = iconKey, deviceId = deviceId, steps = steps)
}

data class MacroEditorUiState(
    val draft: MacroDraft,
    val isNew: Boolean,
    val tvs: List<TvDevice> = emptyList(),
    val run: MacroRunState = MacroRunState.Idle,
    val loaded: Boolean = false,
) {
    val canSave: Boolean get() = draft.name.isNotBlank() && draft.steps.isNotEmpty()
    val canAddStep: Boolean get() = draft.steps.size < Macro.MAX_STEPS
}

sealed interface MacroEditorEvent {
    data object Saved : MacroEditorEvent
    data object Deleted : MacroEditorEvent
}

/** Creates (no `macroId` argument) or edits a scene. Nothing is written until [save]. */
@HiltViewModel
class MacroEditorViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val repository: MacroRepository,
    private val runner: MacroRunner,
    tvRepository: TvRepository,
) : ViewModel() {

    private val editingId: String? = savedStateHandle.get<String>(ARG_MACRO_ID)?.takeIf { it.isNotBlank() }
    private val draft = MutableStateFlow(MacroDraft(id = editingId ?: UUID.randomUUID().toString()))
    private val loaded = MutableStateFlow(editingId == null)

    val uiState: StateFlow<MacroEditorUiState> =
        combine(draft, tvRepository.devices, runner.state, loaded) { d, tvs, run, isLoaded ->
            MacroEditorUiState(d, editingId == null, tvs, run.takeIf { it.activeMacroId == d.id } ?: MacroRunState.Idle, isLoaded)
        }.stateIn(viewModelScope, SharingStarted.Eagerly, MacroEditorUiState(draft.value, editingId == null))

    private val _events = Channel<MacroEditorEvent>(Channel.BUFFERED)
    val events: Flow<MacroEditorEvent> = _events.receiveAsFlow()

    init {
        if (editingId != null) {
            viewModelScope.launch {
                repository.get(editingId)?.let { m -> draft.value = MacroDraft(m.id, m.name, m.iconKey, m.deviceId, m.steps) }
                loaded.value = true
            }
        }
    }

    fun setName(name: String) = draft.update { it.copy(name = name.take(Macro.MAX_NAME_LENGTH)) }

    fun setIcon(key: String) = draft.update { it.copy(iconKey = key) }

    /** `null` = whichever TV is selected when the scene runs. */
    fun setDevice(id: String?) = draft.update { it.copy(deviceId = id) }

    fun addStep(step: MacroStep) = draft.update { if (it.steps.size >= Macro.MAX_STEPS) it else it.copy(steps = it.steps + step) }

    fun replaceStep(index: Int, step: MacroStep) = draft.update { d ->
        if (index !in d.steps.indices) d else d.copy(steps = d.steps.toMutableList().also { it[index] = step })
    }

    fun removeStep(index: Int) = draft.update { d ->
        if (index !in d.steps.indices) d else d.copy(steps = d.steps.toMutableList().also { it.removeAt(index) })
    }

    /** Moves step [index] by [offset] (−1 = up, +1 = down). */
    fun moveStep(index: Int, offset: Int) = draft.update { d ->
        val to = index + offset
        if (index !in d.steps.indices || to !in d.steps.indices) d
        else d.copy(steps = d.steps.toMutableList().also { it.add(to, it.removeAt(index)) })
    }

    /** Runs the draft as it is now, without saving. */
    fun tryRun() {
        val state = uiState.value
        if (state.draft.steps.isEmpty()) return
        runner.run(state.draft.toMacro().let { if (it.name.isBlank()) it.copy(name = "…") else it })
    }

    fun stop() = runner.cancel()

    fun save() {
        val state = uiState.value
        if (!state.canSave) return
        viewModelScope.launch {
            repository.save(state.draft.toMacro())
            _events.send(MacroEditorEvent.Saved)
        }
    }

    fun delete() {
        val id = editingId ?: return
        viewModelScope.launch {
            repository.delete(id)
            _events.send(MacroEditorEvent.Deleted)
        }
    }

    companion object {
        /** Name of the optional `macroId` argument of the editor route. */
        const val ARG_MACRO_ID = "macroId"
    }
}
