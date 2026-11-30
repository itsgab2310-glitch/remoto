package app.remoto.ui.theme

import android.os.Build
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import app.remoto.core.data.settings.ThemeSkin

/**
 * Dark glass theme. [accentArgb] comes from `AppSettings.accentColor`: `null` = periwinkle,
 * [RemotoPalette.SYSTEM_ACCENT] = Material You primary on Android 12+ (periwinkle before), anything else = that
 * color. [reduceMotion] defaults to the system "remove animations" setting.
 */
@Composable
fun RemotoTheme(
    skin: ThemeSkin = ThemeSkin.DEFAULT,
    accentArgb: Long? = null,
    reduceMotion: Boolean? = null,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val accent = when {
        accentArgb == null -> RemotoPalette.Periwinkle
        accentArgb == RemotoPalette.SYSTEM_ACCENT ->
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) dynamicDarkColorScheme(context).primary else RemotoPalette.Periwinkle
        else -> Color(accentArgb.toInt())
    }
    val colors = remember(skin, accent) { remotoColors(skin, accent) }
    val scheme = darkColorScheme(
        primary = accent,
        onPrimary = colors.onAccent,
        secondary = accent,
        onSecondary = colors.onAccent,
        background = colors.backgroundBottom,
        onBackground = colors.textPrimary,
        surface = colors.backgroundBottom,
        onSurface = colors.textPrimary,
        surfaceVariant = Color(0xFF1C202C),
        onSurfaceVariant = colors.textSecondary,
        surfaceContainer = Color(0xFF181B25),
        surfaceContainerHigh = Color(0xFF1E2230),
        surfaceContainerHighest = Color(0xFF252A39),
        surfaceContainerLow = Color(0xFF15181F),
        outline = Color.White.copy(alpha = 0.18f),
        outlineVariant = Color.White.copy(alpha = 0.09f),
        error = colors.danger,
        onError = colors.onAccent,
    )
    val reduce = reduceMotion ?: remember(context) { context.isReduceMotionEnabled() }
    CompositionLocalProvider(
        LocalRemotoColors provides colors,
        LocalReduceMotion provides reduce,
    ) {
        MaterialTheme(colorScheme = scheme, typography = remember { remotoTypography() }, content = content)
    }
}

/** Shortcuts to the Remoto design tokens. */
object Remoto {
    val colors: RemotoColors
        @Composable @ReadOnlyComposable get() = LocalRemotoColors.current

    val reduceMotion: Boolean
        @Composable @ReadOnlyComposable get() = LocalReduceMotion.current
}
