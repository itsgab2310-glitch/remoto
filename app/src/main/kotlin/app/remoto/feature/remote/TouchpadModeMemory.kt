package app.remoto.feature.remote

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import javax.inject.Inject
import javax.inject.Singleton

/** Last touchpad mode per TV, kept in memory for the app session (a fresh start goes back to the arrows). */
@Singleton
class TouchpadModeMemory @Inject constructor() {
    private val modes = MutableStateFlow<Map<String, TouchpadMode>>(emptyMap())

    fun mode(deviceId: String): Flow<TouchpadMode> =
        modes.map { it[deviceId] ?: TouchpadMode.ARROWS }.distinctUntilChanged()

    fun set(deviceId: String, mode: TouchpadMode) = modes.update { it + (deviceId to mode) }
}
