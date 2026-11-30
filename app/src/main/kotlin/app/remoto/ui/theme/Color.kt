package app.remoto.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import app.remoto.core.data.settings.ThemeSkin

/**
 * The Remoto palette: a dark, glassy surface system with one user-selectable [accent].
 * The dark look is kept for every skin; [ThemeSkin] only tweaks the background and the glass.
 */
@Immutable
data class RemotoColors(
    /** Top-center color of the radial background. */
    val backgroundTop: Color,
    /** Edge color of the radial background. */
    val backgroundBottom: Color,
    /** Fill of glass surfaces (white at a low alpha). */
    val glass: Color,
    /** Fill of pressed / selected glass. */
    val glassStrong: Color,
    /** 1dp border of glass surfaces. */
    val glassBorder: Color,
    /** Top inner highlight of glass surfaces. */
    val glassHighlight: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val accent: Color,
    /** Content drawn on a filled [accent] surface. */
    val onAccent: Color,
    val danger: Color,
    val dangerSoft: Color,
    val success: Color,
    val warning: Color,
    /** Offline / neutral status. */
    val idle: Color,
    val shadow: Color,
)

/** Palette constants from the approved visual direction. */
object RemotoPalette {
    val BackgroundTop = Color(0xFF1A1E2B)
    val BackgroundBottom = Color(0xFF0D0F14)
    val TextPrimary = Color(0xFFECEEF3)
    val TextSecondary = Color(0xFFA3A9B8)
    val Periwinkle = Color(0xFF8FA2FF)
    val Mint = Color(0xFF5DD3B6)
    val Amber = Color(0xFFFFB86B)
    val Pink = Color(0xFFF28DD8)
    val Power = Color(0xFFFF7A59)
    val PowerSoft = Color(0xFFFF8A6B)
    val Success = Color(0xFF5DD39E)
    val Warning = Color(0xFFFFB86B)
    val Idle = Color(0xFF7D8494)
    val OnAccent = Color(0xFF0D0F14)

    /** Accent swatches offered in Settings, as persisted ARGB values. */
    val AccentSwatches: List<Long> = listOf(0xFF8FA2FF, 0xFF5DD3B6, 0xFFFFB86B, 0xFFF28DD8)

    /**
     * Sentinel stored in `AppSettings.accentColor` for the "System" swatch: tint the accent with Material You
     * (Android 12+). `null` keeps the default periwinkle.
     */
    const val SYSTEM_ACCENT: Long = 0L
}

/** Builds the palette for [skin] and [accent]. */
fun remotoColors(skin: ThemeSkin, accent: Color = RemotoPalette.Periwinkle): RemotoColors {
    val amoled = skin == ThemeSkin.AMOLED
    val minimal = skin == ThemeSkin.MINIMAL
    val classic = skin == ThemeSkin.CLASSIC
    return RemotoColors(
        backgroundTop = if (amoled) Color.Black else RemotoPalette.BackgroundTop,
        backgroundBottom = if (amoled) Color.Black else RemotoPalette.BackgroundBottom,
        glass = Color.White.copy(alpha = if (classic) 0.075f else 0.055f),
        glassStrong = Color.White.copy(alpha = 0.11f),
        glassBorder = Color.White.copy(alpha = if (minimal) 0.0f else 0.085f),
        glassHighlight = Color.White.copy(alpha = if (minimal) 0.0f else if (classic) 0.07f else 0.045f),
        textPrimary = RemotoPalette.TextPrimary,
        textSecondary = RemotoPalette.TextSecondary,
        accent = accent,
        onAccent = RemotoPalette.OnAccent,
        danger = RemotoPalette.Power,
        dangerSoft = RemotoPalette.PowerSoft,
        success = RemotoPalette.Success,
        warning = RemotoPalette.Warning,
        idle = RemotoPalette.Idle,
        shadow = Color.Black.copy(alpha = 0.45f),
    )
}

val LocalRemotoColors = staticCompositionLocalOf { remotoColors(ThemeSkin.DEFAULT) }
