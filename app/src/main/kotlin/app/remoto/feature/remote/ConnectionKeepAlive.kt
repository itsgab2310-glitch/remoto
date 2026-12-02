package app.remoto.feature.remote

import app.remoto.core.connection.TvSessionManager
import app.remoto.di.ApplicationScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Closes the TV connection once nothing has needed it for [GRACE_PERIOD_MS], to save battery.
 * Screens that need the connection [acquire] it while visible and [release] it when they stop; quick trips to
 * the background (or a configuration change) keep the session open.
 */
@Singleton
class ConnectionKeepAlive @Inject constructor(
    private val sessionManager: TvSessionManager,
    @param:ApplicationScope private val scope: CoroutineScope,
) {
    private var holders = 0

    /** Someone (a visible screen, a running scene, a quick action) needs the connection right now. */
    val isHeld: Boolean
        @Synchronized get() = holders > 0
    private var pendingDisconnect: Job? = null

    /** Marks the connection as needed; cancels a pending disconnect. */
    @Synchronized
    fun acquire() {
        holders++
        pendingDisconnect?.cancel()
        pendingDisconnect = null
    }

    /**
     * Balances one [acquire]; the last release schedules a disconnect after [graceMs] (system surfaces such as the
     * widget or the Quick Settings tiles use a shorter grace than the app UI).
     */
    @Synchronized
    fun release(graceMs: Long = GRACE_PERIOD_MS) {
        if (holders == 0) return
        holders--
        if (holders > 0) return
        pendingDisconnect?.cancel()
        pendingDisconnect = scope.launch {
            delay(graceMs)
            sessionManager.disconnect()
        }
    }

    companion object {
        const val GRACE_PERIOD_MS = 30_000L
    }
}
