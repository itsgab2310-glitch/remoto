package app.remoto.feature.devices

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Lightbulb
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import app.remoto.R
import app.remoto.core.model.DiscoveredTv
import app.remoto.core.model.DiscoverySource
import app.remoto.core.model.TvBrand
import app.remoto.core.model.TvProtocol
import app.remoto.ui.components.BodyText
import app.remoto.ui.components.FaceTv
import app.remoto.ui.components.PageTitle
import app.remoto.ui.components.PrimaryButton
import app.remoto.ui.components.RemotoPage
import app.remoto.ui.components.TintedCard
import app.remoto.ui.components.TvMood
import app.remoto.ui.components.WaitingDots
import app.remoto.ui.theme.Remoto
import app.remoto.ui.theme.RemotoShapes
import app.remoto.ui.theme.RemotoTheme
import app.remoto.ui.theme.glass

/** Add a TV by typing its IP address (stateless). */
@Composable
fun AddManualScreen(
    state: AddManualUiState,
    onBack: () -> Unit,
    onInputChange: (String) -> Unit,
    onProbe: () -> Unit,
    onSave: (DiscoveredTv) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = Remoto.colors
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    val label = stringResource(R.string.manual_ip_label)
    val invalid = stringResource(R.string.manual_invalid_address)
    RemotoPage(modifier, onBack = onBack, topLabel = "") {
        PageTitle(stringResource(R.string.manual_title))
        BodyText(stringResource(R.string.manual_body))
        BasicTextField(
            value = state.input,
            onValueChange = onInputChange,
            singleLine = true,
            textStyle = MaterialTheme.typography.titleLarge.copy(color = colors.textPrimary),
            cursorBrush = SolidColor(colors.accent),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Search, autoCorrectEnabled = false),
            keyboardActions = KeyboardActions(onSearch = { onProbe() }),
            modifier = Modifier
                .fillMaxWidth()
                .focusRequester(focus)
                .semantics {
                    contentDescription = label
                    if (state.showInvalidAddress) error(invalid)
                },
            decorationBox = { inner ->
                Column(
                    Modifier
                        .fillMaxWidth()
                        .glass(
                            RemotoShapes.Button,
                            colors,
                            border = if (state.showInvalidAddress) colors.warning else colors.accent.copy(alpha = 0.45f),
                        )
                        .padding(horizontal = 20.dp, vertical = 12.dp),
                ) {
                    Text(label, style = MaterialTheme.typography.labelMedium, color = colors.textSecondary)
                    Box(Modifier.heightIn(min = 32.dp), contentAlignment = Alignment.CenterStart) {
                        if (state.input.isEmpty()) {
                            Text(stringResource(R.string.manual_ip_placeholder), style = MaterialTheme.typography.titleLarge, color = colors.textSecondary.copy(alpha = 0.5f))
                        }
                        inner()
                    }
                }
            },
        )
        if (state.showInvalidAddress) {
            Text(
                invalid,
                style = MaterialTheme.typography.bodyMedium,
                color = colors.warning,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        PrimaryButton(
            text = stringResource(R.string.manual_probe),
            onClick = onProbe,
            modifier = Modifier.fillMaxWidth(),
            // Invalid input still probes: the ViewModel answers with a validation message.
            enabled = state.input.isNotBlank() && state.result != ManualProbeResult.Probing,
            loading = state.result == ManualProbeResult.Probing,
        )
        AnimatedContent(
            targetState = state.result,
            transitionSpec = { fadeIn(tween(250)) togetherWith fadeOut(tween(150)) },
            contentKey = { it::class },
            label = "probe",
        ) { result ->
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                when (result) {
                    ManualProbeResult.Idle -> Unit
                    ManualProbeResult.Probing -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        WaitingDots()
                        Text(stringResource(R.string.manual_probing), style = MaterialTheme.typography.bodyMedium, color = colors.textSecondary)
                    }
                    is ManualProbeResult.Found -> {
                        Text(
                            stringResource(R.string.manual_found_title),
                            style = MaterialTheme.typography.titleMedium,
                            color = colors.textPrimary,
                            modifier = Modifier.semantics { heading() },
                        )
                        result.tvs.forEach { tv -> DiscoveredRow(tv) { onSave(tv) } }
                    }
                    ManualProbeResult.NothingFound -> NothingFound()
                }
            }
        }
    }
}

@Composable
private fun NothingFound() {
    val colors = Remoto.colors
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
        FaceTv(TvMood.PUZZLED, Modifier.widthIn(max = 220.dp).fillMaxWidth(0.6f))
        Text(
            stringResource(R.string.manual_nothing_found),
            style = MaterialTheme.typography.bodyLarge,
            color = colors.textPrimary,
            textAlign = TextAlign.Center,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
        TintedCard(colors.accent, Icons.Rounded.Lightbulb) {
            Text(stringResource(R.string.manual_tips_title), style = MaterialTheme.typography.titleSmall, color = colors.textPrimary)
            listOf(R.string.manual_tip_wifi, R.string.manual_tip_on, R.string.manual_tip_ip).forEach { tip ->
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.Top) {
                    Box(Modifier.padding(top = 8.dp).size(6.dp).glass(CircleShape, colors, fill = colors.accent))
                    Text(stringResource(tip), style = MaterialTheme.typography.bodyMedium, color = colors.textSecondary)
                }
            }
        }
    }
}

@Preview(name = "Add manual · nothing found", widthDp = 390, heightDp = 844)
@Composable
private fun AddManualNothingPreview() {
    RemotoTheme { AddManualScreen(AddManualUiState("192.168.1.99", result = ManualProbeResult.NothingFound), {}, {}, {}, {}) }
}

@Preview(name = "Add manual · found", widthDp = 390, heightDp = 844)
@Composable
private fun AddManualFoundPreview() {
    val tv = DiscoveredTv("BRAVIA XR", "192.168.1.50", TvProtocol.SONY_BRAVIA, TvBrand.SONY, source = DiscoverySource.MANUAL)
    RemotoTheme { AddManualScreen(AddManualUiState("192.168.1.50", result = ManualProbeResult.Found(listOf(tv))), {}, {}, {}, {}) }
}
