package app.remoto.core.input

import app.remoto.core.model.RemoteKey
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Test

class HoldToRepeatTest {

    @Test
    fun `fires at once, then after the initial delay, then at the interval until released`() = runTest {
        val fires = mutableListOf<Pair<Long, Boolean>>()
        val hold = launch { repeatWhileHeld(RepeatProfile.DPAD) { fires += currentTime to it } }
        runCurrent()
        assertThat(fires).containsExactly(0L to false)
        advanceTimeBy(399); runCurrent()
        assertThat(fires).hasSize(1)
        advanceTimeBy(1); runCurrent()
        assertThat(fires.last()).isEqualTo(400L to true)
        advanceTimeBy(180 * 3); runCurrent()
        assertThat(fires.map { it.first }).containsExactly(0L, 400L, 580L, 760L, 940L).inOrder()
        hold.cancel()
        advanceTimeBy(10_000); runCurrent()
        assertThat(fires).hasSize(5)
    }

    @Test
    fun `volume repeats every 220 ms, speeds up mildly after 2 s and stops at 20 steps`() = runTest {
        val times = mutableListOf<Long>()
        val hold = launch { repeatWhileHeld(RepeatProfile.VOLUME) { times += currentTime } }
        advanceTimeBy(60_000); runCurrent()
        hold.cancel()
        assertThat(times).hasSize(20)
        assertThat(times.take(4)).containsExactly(0L, 400L, 620L, 840L).inOrder()
        val gaps = times.zipWithNext { a, b -> b - a }.drop(1)
        assertThat(gaps.toSet()).containsExactly(220L, 180L)
        assertThat(gaps.takeLastWhile { it == 180L }).isNotEmpty()
        assertThat(gaps.dropWhile { it == 220L }.all { it == 180L }).isTrue()
    }

    @Test
    fun `channels repeat slowly`() = runTest {
        val times = mutableListOf<Long>()
        val hold = launch { repeatWhileHeld(RepeatProfile.CHANNEL) { times += currentTime } }
        advanceTimeBy(1_500); runCurrent()
        hold.cancel()
        assertThat(times).containsExactly(0L, 500L, 950L, 1_400L).inOrder()
    }

    @Test
    fun `only volume, channel and arrows repeat`() {
        assertThat(RepeatProfile.forKey(RemoteKey.VOLUME_DOWN)).isEqualTo(RepeatProfile.VOLUME)
        assertThat(RepeatProfile.forKey(RemoteKey.CHANNEL_UP)).isEqualTo(RepeatProfile.CHANNEL)
        assertThat(RepeatProfile.forKey(RemoteKey.LEFT)).isEqualTo(RepeatProfile.DPAD)
        assertThat(RepeatProfile.forKey(RemoteKey.OK)).isNull()
        assertThat(RepeatProfile.forKey(RemoteKey.POWER)).isNull()
    }
}
