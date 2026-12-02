package app.remoto.feature.sleep

import app.remoto.core.data.sleep.SleepTimerState
import app.remoto.core.data.sleep.SleepTimerStore
import app.remoto.testing.FakePreferencesDataStore
import app.remoto.testing.FakeSleepScheduler
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Test

class SleepTimerTest {

    @Test
    fun `plan without fade fires at the end`() {
        val plan = SleepTimerPlan.create(now = 1_000, minutes = 30, fadeVolume = false)
        assertThat(plan.endsAt).isEqualTo(1_000 + 30 * 60_000L)
        assertThat(plan.workDelayMs).isEqualTo(30 * 60_000L)
        assertThat(plan.fadeVolume).isFalse()
    }

    @Test
    fun `plan with fade starts two minutes early`() {
        val plan = SleepTimerPlan.create(now = 0, minutes = 15, fadeVolume = true)
        assertThat(plan.endsAt).isEqualTo(15 * 60_000L)
        assertThat(plan.workDelayMs).isEqualTo(13 * 60_000L)
        assertThat(plan.fadeVolume).isTrue()
    }

    @Test
    fun `too short for a fade, and clamped durations`() {
        assertThat(SleepTimerPlan.create(0, 1, fadeVolume = true).fadeVolume).isFalse()
        assertThat(SleepTimerPlan.create(0, 0, false).endsAt).isEqualTo(60_000L)
        assertThat(SleepTimerPlan.create(0, 100_000, false).endsAt).isEqualTo(SleepTimerPlan.MAX_MINUTES * 60_000L)
    }

    @Test
    fun `fade levels go down to zero`() {
        val levels = SleepTimerPlan.fadeLevels(40)
        assertThat(levels).isInOrder(Comparator.reverseOrder<Int>())
        assertThat(levels.last()).isEqualTo(0)
        assertThat(levels.first()).isLessThan(40)
        assertThat(SleepTimerPlan.fadeLevels(0)).isEmpty()
        assertThat(SleepTimerPlan.fadeLevels(3)).containsExactly(2, 1, 0).inOrder()
    }

    @Test
    fun `minutes left rounds up`() {
        assertThat(SleepTimerPlan.minutesLeft(endsAt = 60_000, now = 0)).isEqualTo(1)
        assertThat(SleepTimerPlan.minutesLeft(endsAt = 61_000, now = 0)).isEqualTo(2)
        assertThat(SleepTimerPlan.minutesLeft(endsAt = 0, now = 5)).isEqualTo(0)
    }

    @Test
    fun `start schedules and stores, cancel clears`() = runTest {
        val scheduler = FakeSleepScheduler()
        val store = SleepTimerStore(FakePreferencesDataStore())
        val timer = SleepTimer(store, scheduler)
        timer.start("tv-1", 45, fadeVolume = true, now = 0)
        assertThat(scheduler.scheduled.single().first).isEqualTo("tv-1")
        assertThat(scheduler.scheduled.single().second.workDelayMs).isEqualTo(43 * 60_000L)
        assertThat(timer.state.first()).isEqualTo(SleepTimerState("tv-1", 45 * 60_000L, true))
        timer.cancel()
        assertThat(scheduler.cancels).isEqualTo(1)
        assertThat(timer.state.first()).isNull()
        assertThat(timer.fadePreference.first()).isTrue()
    }

    @Test
    fun `clearing an older timer keeps the newer one`() = runTest {
        val store = SleepTimerStore(FakePreferencesDataStore())
        store.set(SleepTimerState("tv-1", 2_000, false))
        store.clear(onlyIfEndsAt = 1_000)
        assertThat(store.current()?.endsAt).isEqualTo(2_000)
        store.clear(onlyIfEndsAt = 2_000)
        assertThat(store.current()).isNull()
    }
}
