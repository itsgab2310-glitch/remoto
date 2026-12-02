package app.remoto.feature.voice

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import app.remoto.R
import app.remoto.core.input.contentDescriptionRes
import app.remoto.ui.components.ButtonTone
import app.remoto.ui.components.GlassButton
import app.remoto.ui.theme.Remoto
import app.remoto.ui.theme.RemotoShapes
import app.remoto.ui.theme.glass
import kotlinx.coroutines.delay

/** Text shown for a [VoiceFeedback]. */
@Composable
fun VoiceFeedback.message(): String = when (this) {
    is VoiceFeedback.Done -> when (val c = command) {
        is VoiceCommand.LaunchApp -> stringResource(R.string.app_launch_content_description, c.app.displayName)
        is VoiceCommand.Key -> stringResource(c.key.contentDescriptionRes)
        is VoiceCommand.SetVolume -> stringResource(R.string.step_volume, c.level)
        VoiceCommand.PowerOn -> stringResource(R.string.voice_done_power_on)
        VoiceCommand.PowerOff -> stringResource(R.string.voice_done_power_off)
        is VoiceCommand.Channel -> stringResource(R.string.voice_done_channel, c.number)
        is VoiceCommand.Search -> stringResource(R.string.voice_done_search, c.query)
        is VoiceCommand.RunMacro -> stringResource(R.string.voice_done_macro, c.name)
        is VoiceCommand.Unknown -> stringResource(R.string.voice_not_understood, c.text)
    }
    is VoiceFeedback.NotUnderstood -> stringResource(R.string.voice_not_understood, text)
    is VoiceFeedback.MacroNotFound -> stringResource(R.string.voice_macro_not_found, name)
    is VoiceFeedback.Failed -> stringResource(error.messageRes)
}

/** State holder of the voice command flow: permission, recognizer, overlay. */
@Stable
class VoiceSession internal constructor() {
    var open by mutableStateOf(false)
        internal set
    var state: VoiceState by mutableStateOf(VoiceState.Idle)
        internal set
    var feedback: VoiceFeedback? by mutableStateOf(null)
        internal set
    var onDevice by mutableStateOf(false)
        internal set
    internal var showRationale by mutableStateOf(false)
    internal var showDenied by mutableStateOf(false)
    internal var requestStart: () -> Unit = {}
    internal var retry: () -> Unit = {}
    internal var close: () -> Unit = {}
    internal var finish: () -> Unit = {}

    /** Mic tapped: asks for the permission if needed (with a friendly rationale first), then listens. */
    fun start() = requestStart()
}

/**
 * Wires the mic button to [SpeechRecognizer][android.speech.SpeechRecognizer]: RECORD_AUDIO with a rationale,
 * recognition, then [onResult] for the final text. Draw [VoiceOverlay] with the returned session.
 */
@Composable
fun rememberVoiceSession(onResult: (String) -> VoiceFeedback?): VoiceSession {
    val context = LocalContext.current
    val session = remember { VoiceSession() }
    val currentOnResult by rememberUpdatedState(onResult)
    val recognizer = remember(context) {
        lateinit var created: VoiceRecognizer
        created = VoiceRecognizer(context) { state ->
            session.state = state
            session.onDevice = created.isOnDevice
            if (state is VoiceState.Heard) session.feedback = currentOnResult(state.text)
        }
        created
    }
    DisposableEffect(recognizer) { onDispose { recognizer.stop() } }
    val listen = {
        session.feedback = null
        session.open = true
        recognizer.start()
        session.onDevice = recognizer.isOnDevice
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) listen() else session.showDenied = true
    }
    session.requestStart = {
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (granted) listen() else session.showRationale = true
    }
    session.retry = listen
    session.close = {
        recognizer.stop()
        session.open = false
        session.state = VoiceState.Idle
        session.feedback = null
    }
    session.finish = { recognizer.finish() }

    if (session.showRationale) {
        AlertDialog(
            onDismissRequest = { session.showRationale = false },
            icon = { Icon(Icons.Rounded.Mic, contentDescription = null, tint = Remoto.colors.accent) },
            title = { Text(stringResource(R.string.voice_permission_title)) },
            text = { Text(stringResource(R.string.voice_permission_body)) },
            confirmButton = {
                TextButton(onClick = {
                    session.showRationale = false
                    permission.launch(Manifest.permission.RECORD_AUDIO)
                }) { Text(stringResource(R.string.voice_permission_allow)) }
            },
            dismissButton = { TextButton(onClick = { session.showRationale = false }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
    if (session.showDenied) {
        AlertDialog(
            onDismissRequest = { session.showDenied = false },
            text = { Text(stringResource(R.string.voice_permission_denied)) },
            confirmButton = {
                TextButton(onClick = {
                    session.showDenied = false
                    runCatching {
                        context.startActivity(
                            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                        )
                    }
                }) { Text(stringResource(R.string.voice_open_settings)) }
            },
            dismissButton = { TextButton(onClick = { session.showDenied = false }) { Text(stringResource(R.string.action_close)) } },
        )
    }
    // Close by itself shortly after a command was understood and sent.
    val done = session.feedback is VoiceFeedback.Done
    LaunchedEffect(done, session.state) {
        if (done && session.state is VoiceState.Heard) {
            delay(AUTO_CLOSE_MS)
            session.close()
        }
    }
    return session
}

private const val AUTO_CLOSE_MS = 1_800L

/**
 * Bottom glass card shown while listening: a ring pulsing with the voice, what was heard, the outcome, a privacy
 * note (recognition is done by the phone's speech service) and examples. The ring is static with reduced motion.
 */
@Composable
fun VoiceOverlay(session: VoiceSession, modifier: Modifier = Modifier) {
    if (!session.open) return
    val colors = Remoto.colors
    val title = stringResource(R.string.voice_mic)
    Box(
        modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.55f))
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { session.close() },
        contentAlignment = Alignment.BottomCenter,
    ) {
        Column(
            Modifier
                .padding(16.dp)
                .widthIn(max = 560.dp)
                .fillMaxWidth()
                .glass(RemotoShapes.Card, colors, fill = colors.backgroundTop.copy(alpha = 0.96f))
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
                .semantics { paneTitle = title }
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            val state = session.state
            PulsingMic(listening = state is VoiceState.Listening, level = (state as? VoiceState.Listening)?.level ?: 0f)
            val heading = when (state) {
                is VoiceState.Listening -> state.partial.ifBlank { stringResource(R.string.voice_listening) }
                is VoiceState.Heard -> stringResource(R.string.voice_heard, state.text)
                is VoiceState.Error -> when (state.kind) {
                    VoiceErrorKind.NO_MATCH -> stringResource(R.string.voice_no_match)
                    VoiceErrorKind.UNAVAILABLE -> stringResource(R.string.voice_unavailable)
                    VoiceErrorKind.PERMISSION -> stringResource(R.string.voice_permission_denied)
                    VoiceErrorKind.OTHER -> stringResource(R.string.voice_error)
                }
                VoiceState.Idle -> stringResource(R.string.voice_listening)
            }
            Text(
                heading,
                style = MaterialTheme.typography.titleLarge,
                color = colors.textPrimary,
                textAlign = TextAlign.Center,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
            session.feedback?.let { feedback ->
                Text(
                    feedback.message(),
                    style = MaterialTheme.typography.bodyLarge,
                    color = if (feedback is VoiceFeedback.Done) colors.accent else colors.warning,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Assertive },
                )
            }
            if (state is VoiceState.Listening && state.partial.isBlank()) {
                Text(stringResource(R.string.voice_examples), style = MaterialTheme.typography.bodyMedium, color = colors.textSecondary, textAlign = TextAlign.Center)
            }
            Text(
                stringResource(if (session.onDevice) R.string.voice_privacy_on_device else R.string.voice_privacy),
                style = MaterialTheme.typography.bodySmall,
                color = colors.textSecondary,
                textAlign = TextAlign.Center,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                GlassButton(onClick = { session.close() }, shape = RemotoShapes.Pill) {
                    Text(stringResource(R.string.action_close), style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(horizontal = 20.dp, vertical = 14.dp))
                }
                val canRetry = state is VoiceState.Error || session.feedback !is VoiceFeedback.Done && state is VoiceState.Heard
                if (canRetry) {
                    GlassButton(onClick = { session.retry() }, shape = RemotoShapes.Pill, tone = ButtonTone.Accent) {
                        Text(stringResource(R.string.action_retry), style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(horizontal = 20.dp, vertical = 14.dp))
                    }
                } else if (state is VoiceState.Listening) {
                    GlassButton(onClick = { session.finish() }, shape = RemotoShapes.Pill, tone = ButtonTone.AccentTint) {
                        Text(stringResource(R.string.action_done), style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(horizontal = 20.dp, vertical = 14.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun PulsingMic(listening: Boolean, level: Float) {
    val colors = Remoto.colors
    val reduce = Remoto.reduceMotion
    val loud by animateFloatAsState(level, tween(120), label = "level")
    val pulse = if (listening && !reduce) {
        rememberInfiniteTransition(label = "pulse").animateFloat(
            0f,
            1f,
            infiniteRepeatable(tween(1_400, easing = LinearEasing), RepeatMode.Restart),
            label = "ring",
        ).value
    } else {
        0f
    }
    Box(Modifier.size(132.dp).clearAndSetSemantics { }, contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(132.dp)) {
            val base = 38.dp.toPx()
            if (listening) {
                // Two expanding rings, half a period apart, plus a glow that follows the voice level.
                listOf(pulse, (pulse + 0.5f) % 1f).forEach { p ->
                    drawCircle(colors.accent.copy(alpha = 0.45f * (1f - p)), radius = base + p * 26.dp.toPx(), style = Stroke(2.dp.toPx()))
                }
                drawCircle(
                    Brush.radialGradient(listOf(colors.accent.copy(alpha = 0.35f + 0.3f * loud), Color.Transparent)),
                    radius = base + 10.dp.toPx() + loud * 18.dp.toPx(),
                )
            }
            drawCircle(colors.accent.copy(alpha = if (listening) 1f else 0.5f), radius = base)
        }
        Icon(Icons.Rounded.Mic, contentDescription = null, tint = colors.onAccent, modifier = Modifier.size(34.dp))
    }
}
