package app.remoto.core.input

import android.view.KeyEvent
import androidx.annotation.MainThread
import app.remoto.core.model.RemoteKey
import javax.inject.Inject
import javax.inject.Singleton

/** Something that can take over the phone's volume keys (the remote screen while connected). */
interface VolumeKeyTarget {
    /** Checked on every press: e.g. "setting enabled and TV connected". */
    val acceptsVolumeKeys: Boolean

    /** Called with [RemoteKey.VOLUME_UP] / [RemoteKey.VOLUME_DOWN] for each press and each accepted repeat. */
    fun onVolumeKey(key: RemoteKey)
}

/**
 * Routes the phone's hardware volume keys to the TV. `MainActivity.dispatchKeyEvent` forwards every key event to
 * [onKeyEvent]; a screen [register]s itself while visible and [unregister]s when it stops.
 *
 * A press is consumed only when a target is registered and [VolumeKeyTarget.acceptsVolumeKeys] is true at that
 * moment. The OS auto-repeat (repeated `ACTION_DOWN`) of a consumed press is always consumed but forwarded only at
 * the [profile] cadence (same as the on-screen volume buttons) and up to its step cap; the matching `ACTION_UP` is
 * swallowed too so the system volume panel never shows. Anything else goes to the system as usual.
 */
@Singleton
class VolumeKeyRouter(private val profile: RepeatProfile) {

    @Inject
    constructor() : this(RepeatProfile.VOLUME)

    private class Hold(val pressedAt: Long, var lastSentAt: Long, var steps: Int)

    private var target: VolumeKeyTarget? = null
    private val holds = mutableMapOf<Int, Hold>()

    @MainThread
    fun register(target: VolumeKeyTarget) {
        this.target = target
    }

    /** Ignored when [target] is not the registered one (a newer screen may already have registered). */
    @MainThread
    fun unregister(target: VolumeKeyTarget) {
        if (this.target === target) {
            this.target = null
            holds.clear()
        }
    }

    /**
     * @param keyCode `KeyEvent.getKeyCode()`.
     * @param action `KeyEvent.getAction()`.
     * @param repeatCount `KeyEvent.getRepeatCount()`; > 0 for OS auto-repeats.
     * @param eventTimeMs `KeyEvent.getEventTime()` (uptime millis).
     * @return `true` when the event was consumed and must not reach the system.
     */
    @MainThread
    fun onKeyEvent(keyCode: Int, action: Int, repeatCount: Int, eventTimeMs: Long): Boolean {
        val key = when (keyCode) {
            KeyEvent.KEYCODE_VOLUME_UP -> RemoteKey.VOLUME_UP
            KeyEvent.KEYCODE_VOLUME_DOWN -> RemoteKey.VOLUME_DOWN
            else -> return false
        }
        return when (action) {
            KeyEvent.ACTION_DOWN -> onDown(keyCode, key, repeatCount, eventTimeMs)
            KeyEvent.ACTION_UP -> holds.remove(keyCode) != null
            else -> false
        }
    }

    private fun onDown(keyCode: Int, key: RemoteKey, repeatCount: Int, now: Long): Boolean {
        val hold = holds[keyCode]
        if (repeatCount > 0 && hold != null) {
            val current = target?.takeIf { it.acceptsVolumeKeys } ?: return true // keep swallowing this hold
            val heldMs = now - hold.pressedAt
            val due = if (hold.steps == 1) profile.initialDelayMs else profile.intervalAt(heldMs)
            if (hold.steps < profile.maxSteps && now - hold.lastSentAt >= due) {
                hold.steps++
                hold.lastSentAt = now
                current.onVolumeKey(key)
            }
            return true
        }
        val current = target?.takeIf { it.acceptsVolumeKeys }
        if (current == null) {
            holds.remove(keyCode)
            return false
        }
        holds[keyCode] = Hold(pressedAt = now, lastSentAt = now, steps = 1)
        current.onVolumeKey(key)
        return true
    }
}
