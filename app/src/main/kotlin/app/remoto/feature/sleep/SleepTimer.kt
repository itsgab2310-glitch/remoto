package app.remoto.feature.sleep

import android.content.Context
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import app.remoto.core.data.sleep.SleepTimerState
import app.remoto.core.data.sleep.SleepTimerStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/** Schedules / cancels the background work that turns the TV off. */
interface SleepTimerScheduler {
    fun schedule(deviceId: String, plan: SleepTimerPlan)
    fun cancel()
}

/** [SleepTimerScheduler] on WorkManager: one unique one-time work, so a new timer replaces the previous one. */
class WorkManagerSleepScheduler @Inject constructor(@param:ApplicationContext private val context: Context) : SleepTimerScheduler {
    override fun schedule(deviceId: String, plan: SleepTimerPlan) {
        val request = OneTimeWorkRequestBuilder<SleepTimerWorker>()
            .setInitialDelay(plan.workDelayMs, TimeUnit.MILLISECONDS)
            .setInputData(
                workDataOf(
                    SleepTimerWorker.KEY_DEVICE to deviceId,
                    SleepTimerWorker.KEY_ENDS_AT to plan.endsAt,
                    SleepTimerWorker.KEY_FADE to plan.fadeVolume,
                ),
            )
            .addTag(WORK_NAME)
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(WORK_NAME, ExistingWorkPolicy.REPLACE, request)
    }

    override fun cancel() {
        WorkManager.getInstance(context).cancelUniqueWork(WORK_NAME)
    }

    companion object {
        const val WORK_NAME = "sleep_timer"
    }
}

/**
 * The sleep timer: turns a TV off after a delay, even with the app closed (WorkManager), optionally fading the volume
 * over the last two minutes. One timer at a time; [state] is what the remote shows.
 */
@Singleton
class SleepTimer @Inject constructor(
    private val store: SleepTimerStore,
    private val scheduler: SleepTimerScheduler,
) {
    /** The pending timer, `null` when none. */
    val state: Flow<SleepTimerState?> = store.state

    /** Last "fade the volume" choice, to pre-fill the sheet. */
    val fadePreference: Flow<Boolean> = store.fadePreference

    /** Starts (or replaces) the timer: [deviceId] turns off in [minutes]. */
    suspend fun start(deviceId: String, minutes: Int, fadeVolume: Boolean, now: Long = System.currentTimeMillis()): SleepTimerPlan {
        val plan = SleepTimerPlan.create(now, minutes, fadeVolume)
        store.set(SleepTimerState(deviceId, plan.endsAt, fadeVolume))
        scheduler.schedule(deviceId, plan)
        return plan
    }

    suspend fun cancel() {
        scheduler.cancel()
        store.clear()
    }
}
