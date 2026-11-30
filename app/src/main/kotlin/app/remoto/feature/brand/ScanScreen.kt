package app.remoto.feature.brand

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import app.remoto.R
import app.remoto.core.model.DiscoveredTv
import app.remoto.core.model.DiscoverySource
import app.remoto.core.model.TvBrand
import app.remoto.core.model.TvProtocol
import app.remoto.feature.devices.DiscoveredRow
import app.remoto.ui.components.DashedButton
import app.remoto.ui.components.EntranceItem
import app.remoto.ui.components.PageTitle
import app.remoto.ui.components.RemotoPage
import app.remoto.ui.components.ScanningSpinner
import app.remoto.ui.theme.Remoto
import app.remoto.ui.theme.RemotoTheme

/** Scan results for the chosen brand, "Mostra tutte" for the other TVs, rescan and manual IP entry. */
@Composable
fun ScanScreen(
    state: ScanUiState,
    onBack: () -> Unit,
    onAdd: (DiscoveredTv) -> Unit,
    onShowAll: () -> Unit,
    onRescan: () -> Unit,
    onAddManual: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = Remoto.colors
    val title = if (state.brand == BrandChoice.OTHER) {
        stringResource(R.string.devices_scanning)
    } else {
        stringResource(R.string.scan_title, stringResource(state.brand.shortNameRes))
    }
    RemotoPage(modifier, onBack = onBack, topLabel = stringResource(state.brand.nameRes)) {
        EntranceItem(0) { PageTitle(title) }
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                stringResource(R.string.devices_found_title),
                style = MaterialTheme.typography.titleMedium,
                color = colors.textPrimary,
                modifier = Modifier.weight(1f).semantics { heading() },
            )
            AnimatedVisibility(state.isScanning, enter = fadeIn(), exit = fadeOut()) { ScanningSpinner() }
            if (!state.isScanning) {
                TextButton(onClick = onRescan) {
                    Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.size(6.dp))
                    Text(stringResource(R.string.devices_scan_again))
                }
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (state.visible.isEmpty()) {
                Text(
                    stringResource(if (state.isScanning) R.string.devices_scanning else R.string.scan_none),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textSecondary,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
            state.visible.forEachIndexed { index, tv ->
                EntranceItem(index) { DiscoveredRow(tv) { onAdd(tv) } }
            }
            if (!state.showAll && state.others.isNotEmpty()) {
                TextButton(onClick = onShowAll, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    Icon(Icons.Rounded.Visibility, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.size(6.dp))
                    Text(stringResource(R.string.scan_show_all, state.others.size))
                }
            }
        }
        DashedButton(
            stringResource(R.string.devices_add_manual),
            Icons.Rounded.Add,
            onAddManual,
            Modifier.fillMaxWidth().padding(top = 8.dp),
        )
    }
}

@Preview(widthDp = 390, heightDp = 844)
@Composable
private fun ScanPreview() {
    val sony = DiscoveredTv("BRAVIA XR", "192.168.1.50", TvProtocol.ANDROID_TV_REMOTE_V2, TvBrand.SONY, source = DiscoverySource.MDNS)
    val fire = DiscoveredTv("Fire TV", "192.168.1.51", TvProtocol.FIRE_TV, TvBrand.AMAZON, source = DiscoverySource.MDNS)
    RemotoTheme { ScanScreen(ScanUiState(BrandChoice.SONY, listOf(sony), listOf(fire), isScanning = true), {}, {}, {}, {}, {}) }
}
