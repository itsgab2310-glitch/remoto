package app.remoto.feature.sleep

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import app.remoto.core.connection.TvSessionManager
import app.remoto.core.data.TvRepository
import app.remoto.core.data.sleep.SleepTimerStore
import app.remoto.core.model.ConnectionState
import app.remoto.core.model.RemoteKey
import app.remoto.core.model.TvCapability
import app.remoto.core.model.TvController
import app.remoto.core.model.TvException
import app.remoto.feature.remote.ConnectionKeepAlive
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/** Dependencies of [SleepTimerWorker] (plain WorkManager worker; Hilt singletons reached through this entry point). */
@EntryPoint
@InstallIn(SingletonComponent::class)
interface SleepTimerEntryPoint {
    fun tvRepository(): TvRepository
    fun sessionManager(): TvSessionManager
    fun sleepTimerStore(): SleepTimerStore
    fun keepAlive(): ConnectionKeepAlive
}

/**
 * Turns the TV off when the sleep timer ends. Started [SleepTimerPlan.FADE_LEAD_MS] early when fading: it lowers the
 * volume step by step (if the TV can set it), sends `POWER_OFF` (falling back to `POWER`) at the end time, then puts
 * the volume back so the TV is not silent next time (the TV is already going to standby, so this is inaudible).
 */
class SleepTimerWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val deviceId = inputData.getString(KEY_DEVICE) ?: return Result.success()
        val endsAt = inputData.getLong(KEY_ENDS_AT, 0L)
        val fade = inputData.getBoolean(KEY_FADE, false)
        val deps = EntryPointAccessors.fromApplication(applicationContext, SleepTimerEntryPoint::class.java)
        val store = deps.sleepTimerStore()
        // Cancelled or replaced meanwhile: nothing to do.
        if (store.current()?.endsAt != endsAt) return Result.success()
        val device = deps.tvRepository().get(deviceId) ?: run {
            store.clear(endsAt)
            return Result.success()
        }
        val session = deps.sessionManager()
        val keepAlive = deps.keepAlive()
        keepAlive.acquire()
        try {
            if (session.device.value?.id != device.id || session.controller.value == null) session.select(device) else session.connect()
            val controller = awaitConnected(session, device.id)
            var restoreLevel: Int? = null
            if (fade && controller != null && TvCapability.VOLUME_SET in controller.capabilities) {
                controller.volume.value?.level?.let { start ->
                    restoreLevel = start
                    fadeOut(controller, start, endsAt)
                }
            }
            val remaining = endsAt - System.currentTimeMillis()
            if (remaining > 0) delay(remaining)
            val target = controller ?: awaitConnected(session, device.id)
            // Not reachable at all: most likely already off. Nothing to retry.
            if (target != null) powerOff(target, restoreLevel)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Best effort: the TV may have been turned off by hand or left the network.
        } finally {
            keepAlive.release()
            store.clear(endsAt)
        }
        return Result.success()
    }

    private suspend fun fadeOut(controller: TvController, start: Int, endsAt: Long) {
        val levels = SleepTimerPlan.fadeLevels(start)
        if (levels.isEmpty()) return
        val interval = ((endsAt - System.currentTimeMillis()) / (levels.size + 1)).coerceAtLeast(1_000)
        for (level in levels) {
            delay(interval)
            try {
                controller.setVolume(level)
            } catch (_: TvException) {
                return
            }
        }
    }

    private suspend fun powerOff(controller: TvController, restoreLevel: Int?) {
        try {
            controller.sendKey(RemoteKey.POWER_OFF)
        } catch (_: TvException) {
            controller.sendKey(RemoteKey.POWER)
        }
        if (restoreLevel != null) {
            delay(RESTORE_DELAY_MS)
            runCatching { controller.setVolume(restoreLevel) }.exceptionOrNull()?.let { if (it is CancellationException) throw it }
        }
    }

    private suspend fun awaitConnected(session: TvSessionManager, deviceId: String): TvController? =
        withTimeoutOrNull(CONNECT_TIMEOUT_MS) {
            combine(session.state, session.device) { state, selected -> state == ConnectionState.Connected && selected?.id == deviceId }
                .first { it }
            session.controller.value
        }

    companion object {
        const val KEY_DEVICE = "device_id"
        const val KEY_ENDS_AT = "ends_at"
        const val KEY_FADE = "fade"
        private const val CONNECT_TIMEOUT_MS = 20_000L
        private const val RESTORE_DELAY_MS = 800L
    }
}
