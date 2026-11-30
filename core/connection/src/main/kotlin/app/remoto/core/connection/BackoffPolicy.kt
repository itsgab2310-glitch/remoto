package app.remoto.core.connection

import javax.inject.Inject
import kotlin.math.pow
import kotlin.random.Random

/**
 * Exponential backoff with symmetric jitter: `initial × multiplier^attempt`, ±[jitterRatio], capped at [maxDelayMs].
 *
 * With the defaults the delays are roughly 1 s → 2 s → 4 s → 8 s → 16 s → 30 s → 30 s …
 */
class BackoffPolicy(
    val initialDelayMs: Long,
    val maxDelayMs: Long,
    val multiplier: Double,
    val jitterRatio: Double,
    private val random: Random,
) {
    /** Default policy: 1 s initial, ×2, 30 s cap, ±20 % jitter. */
    @Inject
    constructor() : this(
        initialDelayMs = 1_000,
        maxDelayMs = 30_000,
        multiplier = 2.0,
        jitterRatio = 0.2,
        random = Random.Default,
    )

    init {
        require(initialDelayMs > 0) { "initialDelayMs must be positive" }
        require(maxDelayMs >= initialDelayMs) { "maxDelayMs must be >= initialDelayMs" }
        require(multiplier >= 1.0) { "multiplier must be >= 1" }
        require(jitterRatio in 0.0..1.0) { "jitterRatio must be within 0..1" }
    }

    /** Delay to wait before retry number [attempt] (0-based). */
    fun delayFor(attempt: Int): Long {
        val exponential = initialDelayMs * multiplier.pow(attempt.coerceAtLeast(0))
        val base = exponential.coerceAtMost(maxDelayMs.toDouble())
        val jitter = 1.0 + jitterRatio * (random.nextDouble() * 2.0 - 1.0)
        return (base * jitter).toLong().coerceIn(1L, maxDelayMs)
    }
}
