package app.remoto.core.haptics

import android.content.Context
import android.os.Build
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.annotation.RequiresApi
import androidx.compose.runtime.staticCompositionLocalOf
import app.remoto.core.data.settings.AppSettings
import app.remoto.core.data.settings.SettingsRepository
import app.remoto.di.ApplicationScope
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Vibration feedback for remote buttons, scaled by the user's `hapticIntensity` setting (0 = off).
 * Safe on every device: no vibrator, no amplitude control or a refused vibration simply do nothing.
 *
 * In Compose, read it from [LocalHaptics] (provided by `MainActivity`).
 */
@Singleton
class Haptics @Inject constructor(
    @param:ApplicationContext context: Context,
    settings: SettingsRepository,
    @ApplicationScope scope: CoroutineScope,
) {
    private val vibrator: Vibrator? = context.defaultVibrator()?.takeIf { it.hasVibrator() }

    private val intensity = settings.hapticIntensity
        .stateIn(scope, SharingStarted.Eagerly, AppSettings.DEFAULT_HAPTIC_INTENSITY)

    /** Plays [pattern]; [intensityOverride] previews another intensity (e.g. while dragging the settings slider). */
    fun perform(pattern: HapticPattern, intensityOverride: Int? = null) {
        val vibrator = vibrator ?: return
        val spec = hapticSpec(pattern, intensityOverride ?: intensity.value, vibrator.hasAmplitudeControl(), Build.VERSION.SDK_INT)
        val effect = spec.toEffect() ?: return
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                vibrator.vibrate(effect, VibrationAttributes.createForUsage(VibrationAttributes.USAGE_TOUCH))
            } else {
                vibrator.vibrate(effect)
            }
        } catch (_: RuntimeException) {
            // SecurityException / vendor quirks: feedback is never worth a crash.
        }
    }

    private fun HapticSpec.toEffect(): VibrationEffect? = when (this) {
        HapticSpec.None -> null
        is HapticSpec.OneShot -> VibrationEffect.createOneShot(durationMs, amplitude)
        is HapticSpec.Waveform -> VibrationEffect.createWaveform(timingsMs.toLongArray(), amplitudes.toIntArray(), -1)
        is HapticSpec.Predefined ->
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) predefined(effect) else null
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun predefined(effect: PredefinedEffect): VibrationEffect = VibrationEffect.createPredefined(
        when (effect) {
            PredefinedEffect.CLICK -> VibrationEffect.EFFECT_CLICK
            PredefinedEffect.DOUBLE_CLICK -> VibrationEffect.EFFECT_DOUBLE_CLICK
            PredefinedEffect.HEAVY_CLICK -> VibrationEffect.EFFECT_HEAVY_CLICK
            PredefinedEffect.TICK -> VibrationEffect.EFFECT_TICK
        },
    )
}

private fun Context.defaultVibrator(): Vibrator? =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        getSystemService(VibratorManager::class.java)?.defaultVibrator
    } else {
        @Suppress("DEPRECATION")
        getSystemService(Vibrator::class.java)
    }

/** [Haptics] for composables; provided at the root by `MainActivity`. */
val LocalHaptics = staticCompositionLocalOf<Haptics> { error("LocalHaptics not provided") }
