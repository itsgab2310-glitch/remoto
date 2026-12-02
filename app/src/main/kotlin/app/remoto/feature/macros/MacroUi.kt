package app.remoto.feature.macros

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Launch
import androidx.compose.material.icons.rounded.HourglassTop
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.RadioButtonChecked
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.remoto.R
import app.remoto.core.input.contentDescriptionRes
import app.remoto.core.model.MacroStep
import app.remoto.ui.theme.Remoto
import java.text.DecimalFormat

/** Kinds of step offered by the editor, in menu order. */
enum class StepKind(val labelRes: Int, val icon: ImageVector) {
    POWER_ON(R.string.step_type_power_on, Icons.Rounded.PowerSettingsNew),
    POWER_OFF(R.string.step_type_power_off, Icons.Rounded.PowerSettingsNew),
    KEY(R.string.step_type_key, Icons.Rounded.RadioButtonChecked),
    APP(R.string.step_type_app, Icons.AutoMirrored.Rounded.Launch),
    VOLUME(R.string.step_type_volume, Icons.AutoMirrored.Rounded.VolumeUp),
    WAIT(R.string.step_type_wait, Icons.Rounded.HourglassTop),
    TEXT(R.string.step_type_text, Icons.Rounded.Keyboard),
    ;

    /** Steps of this kind carry values the user must choose. */
    val hasParameters: Boolean get() = this != POWER_ON && this != POWER_OFF
}

val MacroStep.kind: StepKind
    get() = when (this) {
        MacroStep.PowerOn -> StepKind.POWER_ON
        MacroStep.PowerOff -> StepKind.POWER_OFF
        is MacroStep.Key -> StepKind.KEY
        is MacroStep.LaunchApp -> StepKind.APP
        is MacroStep.SetVolume -> StepKind.VOLUME
        is MacroStep.Wait -> StepKind.WAIT
        is MacroStep.Text -> StepKind.TEXT
    }

private val secondsFormat = DecimalFormat("0.#")

/** Seconds of [ms] as "1.5" / "3" (locale decimal separator). */
fun formatSeconds(ms: Long): String = secondsFormat.format(ms / 1000.0)

/** One-line description of a step ("Premi OK ×3", "Apri Netflix", "Attendi 3 s"). */
@Composable
@ReadOnlyComposable
fun MacroStep.label(): String = when (this) {
    MacroStep.PowerOn -> stringResource(R.string.step_type_power_on)
    MacroStep.PowerOff -> stringResource(R.string.step_type_power_off)
    is MacroStep.Key -> {
        val name = stringResource(key.contentDescriptionRes)
        if (repeat > 1) stringResource(R.string.step_key_repeat, name, repeat) else stringResource(R.string.step_key, name)
    }
    is MacroStep.LaunchApp -> stringResource(R.string.app_launch_content_description, app.displayName)
    is MacroStep.SetVolume -> stringResource(R.string.step_volume, level)
    is MacroStep.Wait -> stringResource(R.string.step_wait, formatSeconds(ms))
    is MacroStep.Text -> stringResource(R.string.step_text, text)
}

/** Circular progress ring with [icon] in the middle (scene play buttons while running). */
@Composable
fun ProgressRing(progress: Float, size: Dp, modifier: Modifier = Modifier, content: @Composable () -> Unit = {}) {
    val colors = Remoto.colors
    val animated by animateFloatAsState(progress.coerceIn(0f, 1f), label = "ring")
    Box(modifier.size(size), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(size)) {
            val stroke = 3.dp.toPx()
            drawCircle(colors.glassStrong, radius = this.size.minDimension / 2 - stroke / 2, style = Stroke(stroke))
            drawArc(
                colors.accent,
                startAngle = -90f,
                sweepAngle = 360f * animated.coerceAtLeast(0.04f),
                useCenter = false,
                style = Stroke(stroke, cap = StrokeCap.Round),
                topLeft = androidx.compose.ui.geometry.Offset(stroke / 2, stroke / 2),
                size = androidx.compose.ui.geometry.Size(this.size.width - stroke, this.size.height - stroke),
            )
        }
        content()
    }
}

/** Icon of a [MacroStep] kind. */
@Composable
fun StepIcon(step: MacroStep, modifier: Modifier = Modifier) {
    Icon(step.kind.icon, contentDescription = null, modifier = modifier)
}
