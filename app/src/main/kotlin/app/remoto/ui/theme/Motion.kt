package app.remoto.ui.theme

import android.content.Context
import android.provider.Settings
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.spring
import androidx.compose.runtime.staticCompositionLocalOf

/** Material 3 "emphasized" easings, for screen transitions. */
object RemotoEasing {
    val Emphasized = CubicBezierEasing(0.2f, 0f, 0f, 1f)
    val EmphasizedDecelerate = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f)
    val EmphasizedAccelerate = CubicBezierEasing(0.3f, 0f, 0.8f, 0.15f)
}

object RemotoMotion {
    /** Screen transition length. */
    const val SCREEN_MS = 300
    /** Delay between two sections of a staggered entrance. */
    const val STAGGER_MS = 50L
    /** Scale of a pressed button. */
    const val PRESSED_SCALE = 0.93f

    /** Bouncy press feedback. */
    fun <T> press(): SpringSpec<T> = spring(Spring.DampingRatioMediumBouncy, Spring.StiffnessMedium)

    /** Entrance of a section; with a gentle overshoot when [overshoot]. */
    fun <T> entrance(overshoot: Boolean = false): SpringSpec<T> =
        spring(if (overshoot) 0.55f else Spring.DampingRatioNoBouncy, Spring.StiffnessMediumLow)
}

/**
 * `true` when the user turned animations off (developer option "Animator duration scale" = 0, or the
 * accessibility "Remove animations" switch, which sets the same value). Decorative animations are skipped then.
 */
val LocalReduceMotion = staticCompositionLocalOf { false }

fun Context.isReduceMotionEnabled(): Boolean =
    Settings.Global.getFloat(contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
