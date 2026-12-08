package app.remoto.feature.brand

import androidx.annotation.StringRes
import app.remoto.R

/** Tile name of a brand. */
@get:StringRes
val BrandChoice.nameRes: Int
    get() = when (this) {
        BrandChoice.SONY -> R.string.brand_sony
        BrandChoice.GOOGLE -> R.string.brand_tile_google
        BrandChoice.FIRE_TV -> R.string.brand_tile_firetv
        BrandChoice.PHILIPS -> R.string.brand_philips
        BrandChoice.TCL -> R.string.brand_tcl
        BrandChoice.HISENSE -> R.string.brand_hisense
        BrandChoice.XIAOMI -> R.string.brand_xiaomi
        BrandChoice.SAMSUNG -> R.string.brand_samsung
        BrandChoice.LG -> R.string.brand_lg
        BrandChoice.ROKU -> R.string.brand_roku
        BrandChoice.SKY -> R.string.brand_sky
        BrandChoice.OTHER -> R.string.brand_tile_other
    }

/** Short name used in sentences ("Cerco la tua …"). */
@get:StringRes
val BrandChoice.shortNameRes: Int
    get() = when (this) {
        BrandChoice.GOOGLE -> R.string.brand_name_google
        else -> nameRes
    }

/** Second line of a tile, or `null`. */
@get:StringRes
val BrandChoice.subtitleRes: Int?
    get() = when (this) {
        BrandChoice.SONY -> R.string.brand_sub_sony
        BrandChoice.GOOGLE -> R.string.brand_sub_google
        BrandChoice.FIRE_TV -> R.string.brand_sub_firetv
        BrandChoice.PHILIPS, BrandChoice.TCL, BrandChoice.HISENSE, BrandChoice.XIAOMI -> R.string.brand_sub_android
        BrandChoice.OTHER -> R.string.brand_sub_other
        BrandChoice.SKY -> R.string.brand_sub_sky
        BrandChoice.SAMSUNG, BrandChoice.LG, BrandChoice.ROKU -> null
    }

/** Drawn monogram of a tile (no real logos). */
val BrandChoice.monogram: String
    get() = when (this) {
        BrandChoice.SONY -> "S"
        BrandChoice.GOOGLE -> "G"
        BrandChoice.FIRE_TV -> "F"
        BrandChoice.PHILIPS -> "P"
        BrandChoice.TCL -> "T"
        BrandChoice.HISENSE -> "H"
        BrandChoice.XIAOMI -> "X"
        BrandChoice.SAMSUNG -> "S"
        BrandChoice.LG -> "LG"
        BrandChoice.ROKU -> "R"
        BrandChoice.SKY -> "Q"
        BrandChoice.OTHER -> "?"
    }
