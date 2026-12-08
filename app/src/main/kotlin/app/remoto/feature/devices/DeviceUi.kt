package app.remoto.feature.devices

import androidx.annotation.StringRes
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bed
import androidx.compose.material.icons.rounded.Kitchen
import androidx.compose.material.icons.rounded.SmartToy
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material.icons.rounded.Weekend
import androidx.compose.material.icons.rounded.Work
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import app.remoto.R
import app.remoto.core.model.TvBrand

/** Icon drawn for this choice. */
val DeviceIcon.vector: ImageVector
    get() = when (this) {
        DeviceIcon.TV -> Icons.Rounded.Tv
        DeviceIcon.LIVING_ROOM -> Icons.Rounded.Weekend
        DeviceIcon.BEDROOM -> Icons.Rounded.Bed
        DeviceIcon.KITCHEN -> Icons.Rounded.Kitchen
        DeviceIcon.OFFICE -> Icons.Rounded.Work
        DeviceIcon.KIDS -> Icons.Rounded.SmartToy
    }

/** Display name of the brand ("TV" for unknown brands). */
@get:StringRes
val TvBrand.labelRes: Int
    get() = when (this) {
        TvBrand.SAMSUNG -> R.string.brand_samsung
        TvBrand.LG -> R.string.brand_lg
        TvBrand.SONY -> R.string.brand_sony
        TvBrand.ROKU -> R.string.brand_roku
        TvBrand.AMAZON -> R.string.brand_amazon
        TvBrand.GOOGLE -> R.string.brand_google
        TvBrand.PHILIPS -> R.string.brand_philips
        TvBrand.TCL -> R.string.brand_tcl
        TvBrand.HISENSE -> R.string.brand_hisense
        TvBrand.XIAOMI -> R.string.brand_xiaomi
        TvBrand.SKY -> R.string.brand_sky
        TvBrand.OTHER -> R.string.brand_other
    }

/** "Sony XR-55A80L", "Sony", or just the model for unknown brands; `null` when nothing is known. */
@Composable
fun brandModelLine(brand: TvBrand, model: String?): String? {
    val modelText = model?.takeIf { it.isNotBlank() }
    return when {
        brand != TvBrand.OTHER && modelText != null -> stringResource(brand.labelRes) + " " + modelText
        brand != TvBrand.OTHER -> stringResource(brand.labelRes)
        else -> modelText
    }
}
