package app.remoto.feature.pairing

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.toMutableStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import app.remoto.R
import app.remoto.ui.components.ChecklistStep
import app.remoto.ui.components.EntranceItem
import app.remoto.ui.components.PageTitle
import app.remoto.ui.components.RemotoPage
import app.remoto.ui.components.TintedCard
import app.remoto.ui.components.WaitingDots
import app.remoto.ui.theme.Remoto
import app.remoto.ui.theme.RemotoTheme
import app.remoto.ui.theme.glass

/** The three setup steps of a Fire TV, in order. */
internal val FireTvSteps = listOf(R.string.firetv_step_1, R.string.firetv_step_2, R.string.firetv_step_3)

/**
 * Reassuring Fire TV (ADB) setup guide: numbered steps, the Vega OS note, a green "it's safe" card and, when
 * [waiting], an animated "waiting for the TV" line. Shared by pairing (read-only steps) and the brand setup
 * checklist ([checkable] = `true`: the steps can be ticked off).
 */
@Composable
fun FireTvGuide(
    waiting: Boolean,
    modifier: Modifier = Modifier,
    showTitle: Boolean = true,
    checkable: Boolean = false,
) {
    val colors = Remoto.colors
    val checked = rememberSaveable(saver = listSaver(save = { it.toList() }, restore = { it.toMutableStateList() })) {
        FireTvSteps.map { false }.toMutableStateList()
    }
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(18.dp)) {
        if (showTitle) PageTitle(stringResource(R.string.firetv_title))
        FireTvSteps.forEachIndexed { index, res ->
            EntranceItem(index + 1) {
                ChecklistStep(
                    number = index + 1,
                    text = stringResource(res),
                    checked = if (checkable) checked[index] else null,
                    onCheckedChange = { checked[index] = it },
                )
            }
        }
        Text(stringResource(R.string.firetv_vega), style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
        TintedCard(colors.success, Icons.Rounded.Shield) {
            Text(stringResource(R.string.firetv_safe), style = MaterialTheme.typography.bodyMedium, color = colors.textPrimary)
            Text(stringResource(R.string.firetv_cancel_hint), style = MaterialTheme.typography.bodySmall, color = colors.textSecondary)
        }
        if (waiting) WaitingForTv()
    }
}

/** Animated dots + "In attesa della conferma sulla TV…". */
@Composable
fun WaitingForTv(modifier: Modifier = Modifier) {
    Row(
        modifier
            .fillMaxWidth()
            .glass(app.remoto.ui.theme.RemotoShapes.Pill, Remoto.colors)
            .padding(horizontal = 20.dp, vertical = 16.dp)
            .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        WaitingDots()
        Text(stringResource(R.string.pairing_waiting_tv), style = MaterialTheme.typography.bodyMedium, color = Remoto.colors.textPrimary)
    }
}

/** Standalone guide page, reachable from the "ADB debugging is off" error. */
@Composable
fun FireTvGuideScreen(onBack: () -> Unit, modifier: Modifier = Modifier) {
    RemotoPage(modifier, onBack = onBack, topLabel = stringResource(R.string.firetv_guide_title)) {
        FireTvGuide(waiting = false)
    }
}

@Preview(widthDp = 390, heightDp = 844)
@Composable
private fun FireTvGuidePreview() {
    RemotoTheme { FireTvGuideScreen(onBack = {}) }
}
