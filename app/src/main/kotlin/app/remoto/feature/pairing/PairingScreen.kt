package app.remoto.feature.pairing

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.remoto.R
import app.remoto.core.model.PairingMethod
import app.remoto.core.model.TvBrand
import app.remoto.core.model.TvDevice
import app.remoto.core.model.TvProtocol
import app.remoto.core.ui.UiError
import app.remoto.ui.components.AnimatedCheck
import app.remoto.ui.components.BodyText
import app.remoto.ui.components.EntranceItem
import app.remoto.ui.components.PageTitle
import app.remoto.ui.components.PrimaryButton
import app.remoto.ui.components.RemotoPage
import app.remoto.ui.components.TvIllustration
import app.remoto.ui.components.WaitingDots
import app.remoto.ui.components.WarningCard
import app.remoto.ui.components.sequentialFade
import app.remoto.ui.theme.Remoto
import app.remoto.ui.theme.RemotoTheme
import app.remoto.ui.theme.SpaceGroteskFamily

private val FireTvGuideSteps = setOf(PairingStep.CONNECTING, PairingStep.REQUESTING_CODE, PairingStep.ACCEPT_ON_TV)

/** Coarse phases of the pairing screen (the old one fades out before the next fades in, never overlapping). */
private enum class PairingPhase { WORKING, CODE, ACCEPT, PAIRED, FAILED, FIRE_TV_SETUP }

private fun PairingUiState.phase(): PairingPhase = when {
    error?.showsFireTvGuide == true -> PairingPhase.FIRE_TV_SETUP
    // A Fire TV always asks to accept on the TV: show its guide right away instead of a generic "connecting" page.
    device?.protocol == TvProtocol.FIRE_TV && step in FireTvGuideSteps -> PairingPhase.ACCEPT
    else -> when (step) {
        PairingStep.CONNECTING, PairingStep.REQUESTING_CODE -> PairingPhase.WORKING
        PairingStep.ENTER_CODE, PairingStep.SUBMITTING -> PairingPhase.CODE
        PairingStep.ACCEPT_ON_TV -> PairingPhase.ACCEPT
        PairingStep.PAIRED -> PairingPhase.PAIRED
        PairingStep.FAILED -> PairingPhase.FAILED
    }
}

/**
 * Pairing screen (stateless): code entry, accept-on-TV guide, progress, success and failure. A complete
 * fixed-length code is submitted automatically.
 */
@Composable
fun PairingScreen(
    state: PairingUiState,
    onBack: () -> Unit,
    onCodeChange: (String) -> Unit,
    onSubmit: () -> Unit,
    onRequestNewCode: () -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    // Auto-submit as soon as a fixed-length code is complete.
    LaunchedEffect(state.code, state.step) {
        if (state.canSubmit && state.codeFormat?.length != null) onSubmit()
    }
    val reduce = Remoto.reduceMotion
    RemotoPage(modifier, onBack = onBack, topLabel = stringResource(R.string.pairing_step, 2, 2)) {
        AnimatedContent(
            targetState = state.phase(),
            transitionSpec = { sequentialFade(reduce) },
            contentAlignment = Alignment.TopStart,
            label = "pairingPhase",
        ) { phase ->
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(18.dp)) {
                when (phase) {
                    PairingPhase.WORKING -> Working(state)
                    PairingPhase.CODE -> CodeEntry(state, onCodeChange, onSubmit, onRequestNewCode)
                    PairingPhase.ACCEPT -> AcceptOnTv(state)
                    PairingPhase.PAIRED -> Paired()
                    PairingPhase.FAILED -> Failed(state, onRetry)
                    PairingPhase.FIRE_TV_SETUP -> {
                        state.error?.let { WarningCard(stringResource(it.messageRes)) }
                        FireTvGuide(waiting = false)
                        PrimaryButton(stringResource(R.string.action_retry), onRetry, Modifier.fillMaxWidth())
                    }
                }
            }
        }
    }
}

@Composable
private fun Illustration(content: @Composable () -> Unit = {}) {
    Box(Modifier.fillMaxWidth().padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
        EntranceItem(0, overshoot = true) {
            TvIllustration(Modifier.widthIn(max = 260.dp).fillMaxWidth(0.72f)) { content() }
        }
    }
}

@Composable
private fun Working(state: PairingUiState) {
    Illustration { WaitingDots() }
    PageTitle(stringResource(R.string.pairing_title_connecting))
    state.instructionsRes?.let { BodyText(stringResource(it)) }
    // While the session retries, show why (e.g. TV unreachable) without leaving the step.
    state.error?.let { WarningCard(stringResource(it.messageRes)) }
}

@Composable
private fun CodeEntry(
    state: PairingUiState,
    onCodeChange: (String) -> Unit,
    onSubmit: () -> Unit,
    onRequestNewCode: () -> Unit,
) {
    val format = state.codeFormat ?: CodeFormat.HEX_6
    val submitting = state.step == PairingStep.SUBMITTING
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    Illustration {
        val length = format.length
        if (length != null) {
            Text(
                state.code.padEnd(length, '•'),
                fontFamily = SpaceGroteskFamily,
                fontWeight = FontWeight.SemiBold,
                fontSize = 22.sp,
                letterSpacing = 4.sp,
                color = Remoto.colors.textPrimary,
            )
        }
    }
    PageTitle(stringResource(if (format == CodeFormat.PRE_SHARED_KEY) R.string.pairing_title_psk else R.string.pairing_title_code))
    state.instructionsRes?.let { BodyText(stringResource(it)) }
    app.remoto.ui.components.CodeInput(
        format = format,
        code = state.code,
        onCodeChange = onCodeChange,
        onDone = onSubmit,
        label = stringResource(if (format == CodeFormat.PRE_SHARED_KEY) R.string.pairing_psk_label else R.string.pairing_code_label),
        isError = state.error != null,
        enabled = !submitting,
        focusRequester = focus,
    )
    state.error?.let { WarningCard(stringResource(it.messageRes)) }
    PrimaryButton(
        text = stringResource(R.string.pairing_connect),
        onClick = onSubmit,
        modifier = Modifier.fillMaxWidth(),
        enabled = state.canSubmit,
        loading = submitting,
    )
    if (format != CodeFormat.PRE_SHARED_KEY) {
        TextButton(onClick = onRequestNewCode, enabled = !submitting, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.pairing_show_code_again), color = Remoto.colors.accent, textAlign = TextAlign.Center)
        }
    }
}

@Composable
private fun AcceptOnTv(state: PairingUiState) {
    if (state.device?.protocol == TvProtocol.FIRE_TV) {
        // While the session retries, show why (e.g. TV unreachable) above the guide.
        state.error?.let { WarningCard(stringResource(it.messageRes)) }
        FireTvGuide(waiting = true)
    } else {
        Illustration { WaitingDots() }
        PageTitle(stringResource(R.string.pairing_title_accept))
        state.instructionsRes?.let { BodyText(stringResource(it)) }
        WaitingForTv()
    }
}

@Composable
private fun Paired() {
    Box(Modifier.fillMaxWidth().padding(top = 48.dp), contentAlignment = Alignment.Center) { AnimatedCheck() }
    Text(
        stringResource(R.string.pairing_success),
        style = MaterialTheme.typography.headlineMedium,
        color = Remoto.colors.textPrimary,
        textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun Failed(state: PairingUiState, onRetry: () -> Unit) {
    Illustration()
    PageTitle(stringResource(R.string.pairing_title_failed))
    WarningCard(stringResource((state.error ?: UiError.PROTOCOL).messageRes))
    if (state.device?.protocol == TvProtocol.FIRE_TV && state.method == PairingMethod.ACCEPT_ON_TV) {
        FireTvGuide(waiting = false, showTitle = false)
    }
    PrimaryButton(stringResource(R.string.action_retry), onRetry, Modifier.fillMaxWidth())
}

private val previewTv = TvDevice("tv-1", "Soggiorno", "192.168.1.40", TvProtocol.ANDROID_TV_REMOTE_V2, TvBrand.SONY)

@Preview(name = "Pairing · code", widthDp = 390, heightDp = 844)
@Composable
private fun PairingCodePreview() {
    RemotoTheme {
        PairingScreen(
            PairingUiState(previewTv, PairingStep.ENTER_CODE, PairingMethod.CODE_ON_TV, CodeFormat.HEX_6, code = "A1B", error = UiError.PAIRING_REJECTED),
            {}, {}, {}, {}, {},
        )
    }
}

@Preview(name = "Pairing · Fire TV", widthDp = 390, heightDp = 1100)
@Composable
private fun PairingFireTvPreview() {
    RemotoTheme {
        PairingScreen(
            PairingUiState(previewTv.copy(protocol = TvProtocol.FIRE_TV, brand = TvBrand.AMAZON), PairingStep.ACCEPT_ON_TV, PairingMethod.ACCEPT_ON_TV),
            {}, {}, {}, {}, {},
        )
    }
}
