package app.remoto.feature.brand

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.toMutableStateList
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import app.remoto.R
import app.remoto.feature.pairing.FireTvGuide
import app.remoto.ui.components.BodyText
import app.remoto.ui.components.ChecklistStep
import app.remoto.ui.components.DashedButton
import app.remoto.ui.components.EntranceItem
import app.remoto.ui.components.PageTitle
import app.remoto.ui.components.PrimaryButton
import app.remoto.ui.components.RemotoPage
import app.remoto.ui.components.TintedCard
import app.remoto.ui.theme.Remoto
import app.remoto.ui.theme.RemotoTheme

/** Title, steps and optional info note of a checklist. */
private data class SetupContent(@StringRes val title: Int, val steps: List<Int>, @StringRes val note: Int?)

private fun SetupKind.content(): SetupContent? = when (this) {
    SetupKind.SONY -> SetupContent(
        R.string.setup_title_sony,
        listOf(R.string.setup_sony_1, R.string.setup_sony_2, R.string.setup_sony_3),
        R.string.setup_sony_note,
    )
    SetupKind.GOOGLE_TV -> SetupContent(
        R.string.setup_title_google,
        listOf(R.string.setup_google_1, R.string.setup_google_2),
        R.string.setup_google_note,
    )
    SetupKind.SAMSUNG -> SetupContent(
        R.string.setup_title_samsung,
        listOf(R.string.setup_samsung_1, R.string.setup_samsung_2, R.string.setup_samsung_3),
        R.string.setup_samsung_note,
    )
    SetupKind.LG -> SetupContent(
        R.string.setup_title_lg,
        listOf(R.string.setup_lg_1, R.string.setup_lg_2, R.string.setup_lg_3),
        R.string.setup_lg_note,
    )
    SetupKind.ROKU -> SetupContent(
        R.string.setup_title_roku,
        listOf(R.string.setup_roku_1, R.string.setup_roku_2),
        R.string.setup_roku_note,
    )
    SetupKind.SKY -> SetupContent(
        R.string.setup_title_sky,
        listOf(R.string.setup_sky_1, R.string.setup_sky_2),
        R.string.setup_sky_note,
    )
    SetupKind.GENERIC -> SetupContent(R.string.setup_title_generic, listOf(R.string.manual_tip_on, R.string.manual_tip_wifi), null)
    SetupKind.FIRE_TV -> null // the shared Fire TV guide
}

/**
 * One-time setup checklist for [brand] before scanning: tickable numbered steps, a note, "Ho fatto, cerca la
 * TV" ([onSearch]), "Salta" ([onSkip]) and the manual IP entry ([onAddManual]).
 */
@Composable
fun BrandSetupScreen(
    brand: BrandChoice,
    onBack: () -> Unit,
    onSearch: () -> Unit,
    onSkip: () -> Unit,
    onAddManual: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val content = brand.setup.content()
    RemotoPage(modifier, onBack = onBack, topLabel = stringResource(brand.nameRes)) {
        if (content == null) {
            EntranceItem(0) { BodyText(stringResource(R.string.setup_intro)) }
            FireTvGuide(waiting = false, checkable = true)
        } else {
            Checklist(content)
        }
        EntranceItem(6) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                PrimaryButton(stringResource(R.string.setup_search), onSearch, Modifier.fillMaxWidth())
                TextButton(onClick = onSkip, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.setup_skip), style = MaterialTheme.typography.labelLarge, color = Remoto.colors.textSecondary)
                }
                DashedButton(stringResource(R.string.devices_add_manual), Icons.Rounded.Add, onAddManual, Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
private fun Checklist(content: SetupContent) {
    val checked = rememberSaveable(content.title, saver = listSaver(save = { it.toList() }, restore = { it.toMutableStateList() })) {
        content.steps.map { false }.toMutableStateList()
    }
    EntranceItem(0) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            PageTitle(stringResource(content.title))
            BodyText(stringResource(R.string.setup_intro))
        }
    }
    content.steps.forEachIndexed { index, res ->
        EntranceItem(index + 1) {
            ChecklistStep(index + 1, stringResource(res), checked = checked[index], onCheckedChange = { checked[index] = it })
        }
    }
    content.note?.let { note ->
        EntranceItem(content.steps.size + 1) {
            TintedCard(Remoto.colors.accent, Icons.Rounded.Info) {
                Text(stringResource(note), style = MaterialTheme.typography.bodyMedium, color = Remoto.colors.textPrimary)
            }
        }
    }
}

@Preview(widthDp = 390, heightDp = 900)
@Composable
private fun BrandSetupSonyPreview() {
    RemotoTheme { BrandSetupScreen(BrandChoice.SONY, {}, {}, {}, {}) }
}
