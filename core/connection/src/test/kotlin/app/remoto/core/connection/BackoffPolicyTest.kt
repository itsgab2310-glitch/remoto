package app.remoto.core.connection

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import kotlin.random.Random

class BackoffPolicyTest {

    @Test
    fun `doubles from one second and caps at thirty`() {
        val policy = noJitterBackoff()
        assertThat((0..7).map(policy::delayFor))
            .containsExactly(1_000L, 2_000L, 4_000L, 8_000L, 16_000L, 30_000L, 30_000L, 30_000L).inOrder()
    }

    @Test
    fun `huge attempt numbers stay capped`() {
        assertThat(noJitterBackoff().delayFor(10_000)).isEqualTo(30_000L)
    }

    @Test
    fun `jitter stays within ratio and never exceeds the cap`() {
        val policy = BackoffPolicy(1_000, 30_000, 2.0, 0.2, Random(42))
        repeat(500) {
            assertThat(policy.delayFor(1)).isIn(com.google.common.collect.Range.closed(1_600L, 2_400L))
            assertThat(policy.delayFor(20)).isAtMost(30_000L)
            assertThat(policy.delayFor(20)).isAtLeast(24_000L)
        }
    }

    @Test
    fun `default policy matches the spec`() {
        val policy = BackoffPolicy()
        assertThat(policy.initialDelayMs).isEqualTo(1_000L)
        assertThat(policy.maxDelayMs).isEqualTo(30_000L)
        assertThat(policy.multiplier).isEqualTo(2.0)
    }
}
