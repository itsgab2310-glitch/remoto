package app.remoto.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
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
    /** Bottom inner shade of glass surfaces (the CLASSIC bevel); transparent for flat skins. */
    val glassShade: Color = Color.Transparent,
    /** Strength of the outer glow drawn around bordered surfaces in the border's color (NEON); 0 = none. */
    val outlineGlow: Float = 0f,
    /** Border width of glass surfaces. */
    val borderWidth: Float = 1f,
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

/**
 * Builds the palette for [skin] and [accent]. Skins never move anything: they only change surfaces, borders, glows
 * and colors, so the remote layout is identical in all of them.
 *
 * - SYSTEM ("Vetro"): frosted glass on a blue-grey radial background (the reference look).
 * - AMOLED: pure black, crisp hairlines, no highlight — saves battery on OLED screens.
 * - CLASSIC: graphite plastic with a bevel (strong top highlight, bottom shade), like a physical remote.
 * - MINIMAL: flat background and flat fills, no borders, no highlights.
 * - NEON: deep indigo, accent-colored outlines with a soft outer glow.
 */
fun remotoColors(skin: ThemeSkin, accent: Color = RemotoPalette.Periwinkle): RemotoColors {
    val base = RemotoColors(
        backgroundTop = RemotoPalette.BackgroundTop,
        backgroundBottom = RemotoPalette.BackgroundBottom,
        glass = Color.White.copy(alpha = 0.055f),
        glassStrong = Color.White.copy(alpha = 0.11f),
        glassBorder = Color.White.copy(alpha = 0.085f),
        glassHighlight = Color.White.copy(alpha = 0.045f),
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
    return when (skin) {
        ThemeSkin.SYSTEM -> base
        ThemeSkin.AMOLED -> base.copy(
            backgroundTop = Color.Black,
            backgroundBottom = Color.Black,
            glass = Color.White.copy(alpha = 0.045f),
            glassStrong = Color.White.copy(alpha = 0.12f),
            glassBorder = Color.White.copy(alpha = 0.14f),
            glassHighlight = Color.Transparent,
        )
        ThemeSkin.CLASSIC -> base.copy(
            backgroundTop = Color(0xFF2C2E35),
            backgroundBottom = Color(0xFF111215),
            glass = Color(0xFF3A3D45).copy(alpha = 0.92f),
            glassStrong = Color(0xFF4A4E58),
            glassBorder = Color.Black.copy(alpha = 0.55f),
            glassHighlight = Color.White.copy(alpha = 0.16f),
            glassShade = Color.Black.copy(alpha = 0.32f),
            textPrimary = Color(0xFFF1EFEA),
            textSecondary = Color(0xFFB1ADA4),
        )
        ThemeSkin.MINIMAL -> base.copy(
            backgroundTop = Color(0xFF121419),
            backgroundBottom = Color(0xFF121419),
            glass = Color.White.copy(alpha = 0.07f),
            glassStrong = Color.White.copy(alpha = 0.14f),
            glassBorder = Color.Transparent,
            glassHighlight = Color.Transparent,
            borderWidth = 0f,
        )
        ThemeSkin.NEON -> base.copy(
            backgroundTop = lerp(Color(0xFF140F2E), accent, 0.16f),
            backgroundBottom = Color(0xFF06050C),
            glass = accent.copy(alpha = 0.05f),
            glassStrong = accent.copy(alpha = 0.16f),
            glassBorder = accent.copy(alpha = 0.7f),
            glassHighlight = Color.Transparent,
            outlineGlow = 1f,
            borderWidth = 1.5f,
            textSecondary = lerp(RemotoPalette.TextSecondary, accent, 0.25f),
        )
    }
}

val LocalRemotoColors = staticCompositionLocalOf { remotoColors(ThemeSkin.DEFAULT) }
