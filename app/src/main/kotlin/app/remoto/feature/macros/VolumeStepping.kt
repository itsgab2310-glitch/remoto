package app.remoto.feature.macros

import app.remoto.core.model.RemoteKey
import app.remoto.core.model.TvCapability
import app.remoto.core.model.TvController
import app.remoto.core.model.TvError
import app.remoto.core.model.TvException
import kotlinx.coroutines.delay
import kotlin.math.abs

/** Stepping the volume never sends more presses than this. */
internal const val MAX_VOLUME_PRESSES = 60

/**
 * Brings the volume to [level]: directly with [TvController.setVolume] when the TV supports it, else by pressing the
 * volume keys from the reported level ([gapMs] apart).
 *
 * @throws TvException [TvError.Unsupported] when the TV can neither set nor report its volume.
 */
suspend fun TvController.applyVolume(level: Int, gapMs: Long) {
    if (TvCapability.VOLUME_SET in capabilities) {
        setVolume(level)
        return
    }
    val current = volume.value ?: throw TvException(TvError.Unsupported(TvCapability.VOLUME_SET))
    val diff = level.coerceIn(0, current.max) - current.level
    val key = if (diff > 0) RemoteKey.VOLUME_UP else RemoteKey.VOLUME_DOWN
    repeat(abs(diff).coerceAtMost(MAX_VOLUME_PRESSES)) { i ->
        if (i > 0) delay(gapMs)
        sendKey(key)
    }
}
