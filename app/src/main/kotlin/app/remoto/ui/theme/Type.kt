package app.remoto.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.DeviceFontFamilyName
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.googlefonts.GoogleFont
import androidx.compose.ui.text.googlefonts.Font as GoogleFontFont
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.remoto.R

private val provider = GoogleFont.Provider(
    providerAuthority = "com.google.android.gms.fonts",
    providerPackage = "com.google.android.gms",
    certificates = R.array.com_google_android_gms_fonts_certs,
)

private val weights = listOf(FontWeight.Normal, FontWeight.Medium, FontWeight.SemiBold, FontWeight.Bold)

/**
 * Downloadable Google font with a local sans-serif fallback for every weight: used while the font loads, without
 * Play Services, offline, and in JVM tests.
 */
private fun downloadable(name: String): FontFamily = FontFamily(
    weights.map { GoogleFontFont(googleFont = GoogleFont(name), fontProvider = provider, weight = it) } +
        weights.map { Font(familyName = DeviceFontFamilyName("sans-serif"), weight = it) },
)

/** Body font. */
val InterFamily: FontFamily = downloadable("Inter")

/** Titles and the OK label. */
val SpaceGroteskFamily: FontFamily = downloadable("Space Grotesk")

/** Material typography mapped onto Inter / Space Grotesk. */
fun remotoTypography(body: FontFamily = InterFamily, display: FontFamily = SpaceGroteskFamily): Typography {
    val base = Typography()
    fun TextStyle.body() = copy(fontFamily = body)
    fun TextStyle.display() = copy(fontFamily = display)
    return Typography(
        displayLarge = base.displayLarge.display(),
        displayMedium = base.displayMedium.display(),
        displaySmall = base.displaySmall.display(),
        headlineLarge = base.headlineLarge.display().copy(fontWeight = FontWeight.SemiBold),
        headlineMedium = base.headlineMedium.display().copy(fontWeight = FontWeight.SemiBold, letterSpacing = (-0.01).em),
        headlineSmall = base.headlineSmall.display().copy(fontWeight = FontWeight.SemiBold, fontSize = 26.sp, lineHeight = 32.sp),
        titleLarge = base.titleLarge.display().copy(fontWeight = FontWeight.SemiBold),
        titleMedium = base.titleMedium.body().copy(fontWeight = FontWeight.SemiBold),
        titleSmall = base.titleSmall.body().copy(fontWeight = FontWeight.SemiBold),
        bodyLarge = base.bodyLarge.body(),
        bodyMedium = base.bodyMedium.body(),
        bodySmall = base.bodySmall.body(),
        labelLarge = base.labelLarge.body().copy(fontWeight = FontWeight.SemiBold),
        labelMedium = base.labelMedium.body().copy(fontWeight = FontWeight.SemiBold, letterSpacing = 0.06.em),
        labelSmall = base.labelSmall.body().copy(fontWeight = FontWeight.Medium),
    )
}
