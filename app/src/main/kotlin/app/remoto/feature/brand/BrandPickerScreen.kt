package app.remoto.feature.brand

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.remoto.R
import app.remoto.ui.components.BodyText
import app.remoto.ui.components.ButtonTone
import app.remoto.ui.components.EntranceItem
import app.remoto.ui.components.GlassButton
import app.remoto.ui.components.NoteText
import app.remoto.ui.components.PageTitle
import app.remoto.ui.components.RemotoPage
import app.remoto.ui.theme.Remoto
import app.remoto.ui.theme.RemotoShapes
import app.remoto.ui.theme.RemotoTheme
import app.remoto.ui.theme.SpaceGroteskFamily
import app.remoto.ui.theme.glass

/**
 * "Che TV hai?": a two-column grid of large glass brand tiles, a full-width "Altro / non so" tile and the
 * disabled "in arrivo" brands with a friendly note.
 */
@Composable
fun BrandPickerScreen(onBack: () -> Unit, onSelect: (BrandChoice) -> Unit, modifier: Modifier = Modifier) {
    RemotoPage(modifier, onBack = onBack, topLabel = stringResource(R.string.devices_add_tv)) {
        EntranceItem(0) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                PageTitle(stringResource(R.string.brand_picker_title))
                BodyText(stringResource(R.string.brand_picker_body))
            }
        }
        var index = 1
        BrandChoice.supported.chunked(2).forEach { row ->
            EntranceItem(index++) { TileRow(row, onSelect) }
        }
        EntranceItem(index++) { BrandTile(BrandChoice.OTHER, onSelect, Modifier.fillMaxWidth(), wide = true) }
        if (BrandChoice.comingSoon.isNotEmpty()) EntranceItem(index++) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    stringResource(R.string.brand_coming_soon),
                    style = MaterialTheme.typography.titleMedium,
                    color = Remoto.colors.textPrimary,
                    modifier = Modifier.padding(top = 8.dp).semantics { heading() },
                )
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    BrandChoice.comingSoon.forEach { BrandTile(it, onSelect, Modifier.weight(1f), compact = true) }
                }
                NoteText(stringResource(R.string.brand_coming_soon_note))
            }
        }
        Spacer(Modifier.size(8.dp))
    }
}

@Composable
private fun TileRow(row: List<BrandChoice>, onSelect: (BrandChoice) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        row.forEach { BrandTile(it, onSelect, Modifier.weight(1f)) }
        if (row.size == 1) Spacer(Modifier.weight(1f))
    }
}

/** A brand tile: monogram badge, name and subtitle. Disabled (with an "in arrivo" label) when unavailable. */
@Composable
private fun BrandTile(
    brand: BrandChoice,
    onSelect: (BrandChoice) -> Unit,
    modifier: Modifier = Modifier,
    wide: Boolean = false,
    compact: Boolean = false,
) {
    val colors = Remoto.colors
    val name = stringResource(brand.nameRes)
    val subtitle = brand.subtitleRes?.let { stringResource(it) }
    val description = if (brand.available) {
        listOfNotNull(name, subtitle).joinToString(", ")
    } else {
        stringResource(R.string.brand_coming_soon_cd, name)
    }
    GlassButton(
        onClick = { onSelect(brand) },
        modifier = modifier.heightIn(min = if (compact) 88.dp else if (wide) 76.dp else 128.dp),
        shape = RemotoShapes.Card,
        tone = if (brand == BrandChoice.OTHER) ButtonTone.AccentTint else ButtonTone.Glass,
        enabled = brand.available,
        contentDescription = description,
    ) {
        if (wide) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Monogram(brand.monogram, colors.accent)
                Column(Modifier.weight(1f)) { TileTexts(name, subtitle, TextAlign.Start) }
            }
        } else {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = if (compact) 12.dp else 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(if (compact) 4.dp else 10.dp),
            ) {
                if (!compact) Monogram(brand.monogram, colors.accent)
                TileTexts(name, subtitle, TextAlign.Center)
                if (!brand.available) {
                    Text(
                        stringResource(R.string.brand_coming_soon),
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.textSecondary,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }
    }
}

@Composable
private fun TileTexts(name: String, subtitle: String?, align: TextAlign) {
    val colors = Remoto.colors
    Text(name, style = MaterialTheme.typography.titleMedium, color = colors.textPrimary, textAlign = align, modifier = Modifier.fillMaxWidth())
    if (subtitle != null) {
        Text(subtitle, style = MaterialTheme.typography.bodySmall, color = colors.textSecondary, textAlign = align, modifier = Modifier.fillMaxWidth())
    }
}

/** Round glass badge with 1–2 letters, standing in for a brand logo. */
@Composable
private fun Monogram(letters: String, tint: Color) {
    Box(
        Modifier
            .size(48.dp)
            .glass(CircleShape, Remoto.colors, fill = tint.copy(alpha = 0.16f), border = tint.copy(alpha = 0.4f))
            .clearAndSetSemantics { },
        contentAlignment = Alignment.Center,
    ) {
        Text(letters, fontFamily = SpaceGroteskFamily, fontWeight = FontWeight.Bold, fontSize = 20.sp, color = tint, maxLines = 1)
    }
}

@Preview(widthDp = 390, heightDp = 1100)
@Composable
private fun BrandPickerPreview() {
    RemotoTheme { BrandPickerScreen(onBack = {}, onSelect = {}) }
}
