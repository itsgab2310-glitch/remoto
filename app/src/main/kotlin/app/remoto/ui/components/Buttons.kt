package app.remoto.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.material3.LocalContentColor
import app.remoto.core.haptics.HapticPattern
import app.remoto.core.input.RepeatProfile
import app.remoto.core.input.contentDescriptionRes
import app.remoto.core.input.holdToRepeat
import app.remoto.core.model.RemoteKey
import app.remoto.ui.theme.Remoto
import app.remoto.ui.theme.RemotoColors
import app.remoto.ui.theme.RemotoShapes
import app.remoto.ui.theme.glass
import app.remoto.ui.theme.softGlow

/** Visual weight of a button. */
enum class ButtonTone {
    /** Plain glass. */
    Glass,
    /** Filled accent with a soft glow (OK, primary actions). */
    Accent,
    /** Glass tinted with the accent (play/pause, current selection). */
    AccentTint,
    /** Glass tinted orange (power). */
    Danger,
    /** No fill until pressed: keys sitting on a larger glass surface (D-pad arrows, rocker halves). */
    Ghost,
}

private data class ToneColors(val fill: Color, val pressedFill: Color, val border: Color, val content: Color, val glow: Color?)

private fun RemotoColors.tone(tone: ButtonTone): ToneColors = when (tone) {
    ButtonTone.Glass -> ToneColors(glass, glassStrong, glassBorder, textPrimary, null)
    ButtonTone.Accent -> ToneColors(accent, accent.copy(alpha = 0.86f), Color.White.copy(alpha = 0.18f), onAccent, accent)
    ButtonTone.AccentTint -> ToneColors(accent.copy(alpha = 0.16f), accent.copy(alpha = 0.26f), accent.copy(alpha = 0.32f), accent, null)
    ButtonTone.Danger -> ToneColors(danger.copy(alpha = 0.14f), danger.copy(alpha = 0.26f), danger.copy(alpha = 0.34f), dangerSoft, null)
    ButtonTone.Ghost -> ToneColors(Color.Transparent, glassStrong, Color.Transparent, textPrimary, null)
}

/** Default haptic feel of a key: CONFIRM for OK / Enter, HEAVY for power, TAP otherwise. */
fun RemoteKey.hapticPattern(): HapticPattern = when (this) {
    RemoteKey.OK, RemoteKey.ENTER -> HapticPattern.CONFIRM
    RemoteKey.POWER, RemoteKey.POWER_ON, RemoteKey.POWER_OFF -> HapticPattern.HEAVY
    else -> HapticPattern.TAP
}

/**
 * A remote key: glass (or [tone]) surface, spring press scale, haptics (TICK on repeats) and press-and-hold
 * auto-repeat from [RepeatProfile.forKey]. Icon-only buttons get the key's TalkBack label; pass
 * [contentDescription] = `null` when [content] shows a text label.
 */
@Composable
fun RemoteKeyButton(
    key: RemoteKey,
    onKey: (RemoteKey, Boolean) -> Unit,
    modifier: Modifier = Modifier,
    shape: Shape = RemotoShapes.Button,
    tone: ButtonTone = ButtonTone.Glass,
    enabled: Boolean = true,
    contentDescription: String? = stringResource(key.contentDescriptionRes),
    content: @Composable BoxScope.() -> Unit,
) {
    val haptics = rememberHapticPlayer()
    val press = rememberPressState()
    PressableSurface(
        press = press,
        modifier = modifier,
        shape = shape,
        tone = tone,
        enabled = enabled,
        input = Modifier
            .semantics(mergeDescendants = true) { if (contentDescription != null) this.contentDescription = contentDescription }
            .holdToRepeat(RepeatProfile.forKey(key), enabled) { isRepeat ->
                haptics.play(if (isRepeat) HapticPattern.TICK else key.hapticPattern())
                onKey(key, isRepeat)
            },
        content = content,
    )
}

/** A tappable glass element for app actions (not TV keys). */
@Composable
fun GlassButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    shape: Shape = RemotoShapes.Button,
    tone: ButtonTone = ButtonTone.Glass,
    enabled: Boolean = true,
    haptic: HapticPattern? = HapticPattern.TAP,
    contentDescription: String? = null,
    role: Role = Role.Button,
    content: @Composable BoxScope.() -> Unit,
) {
    val haptics = rememberHapticPlayer()
    val press = rememberPressState()
    val interaction = remember { MutableInteractionSource() }
    PressableSurface(
        press = press,
        modifier = modifier,
        shape = shape,
        tone = tone,
        enabled = enabled,
        input = Modifier
            .clickable(interactionSource = interaction, indication = null, enabled = enabled, role = role) {
                haptic?.let(haptics::play)
                onClick()
            }
            .semantics(mergeDescendants = true) { if (contentDescription != null) this.contentDescription = contentDescription },
        content = content,
    )
}

/** Shared look of pressable surfaces: tone colors, glow on press for accent, spring scale. */
@Composable
private fun PressableSurface(
    press: PressState,
    modifier: Modifier,
    shape: Shape,
    tone: ButtonTone,
    enabled: Boolean,
    input: Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    val colors = Remoto.colors
    val tc = colors.tone(tone)
    val scale by animatedPressScale(press)
    val glow by animateFloatAsState(if (press.isPressed) 1f else 0f, label = "glow")
    Box(
        modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .alpha(if (enabled) 1f else 0.4f)
            .then(if (tc.glow != null) Modifier.softGlow(tc.glow, 0.45f + 0.55f * glow, spread = 1.45f) else Modifier)
            .glass(shape, colors, fill = if (press.isPressed) tc.pressedFill else tc.fill, border = tc.border)
            .pressTracking(press)
            .then(input),
        contentAlignment = Alignment.Center,
    ) {
        CompositionLocalProvider(LocalContentColor provides tc.content) { content() }
    }
}

/** How a [PillLabel] fits its width. */
enum class PillFit {
    /** Icon + label with roomy padding. */
    ROOMY,
    /** Icon + label with tight padding. */
    TIGHT,
    /** Too narrow for the label: icon only (the label becomes its TalkBack description). */
    ICON_ONLY,
    /** No icon to fall back to: single-line label, ellipsized. */
    ELLIPSIS,
}

/**
 * Picks the [PillFit] for a pill [availablePx] wide (`null`: unbounded) whose single-line label is [textPx] wide.
 * Never lets a label wrap mid-word ("Hom / e").
 */
fun pillFit(availablePx: Int?, textPx: Int, iconPx: Int, gapPx: Int, roomyPaddingPx: Int, tightPaddingPx: Int, hasIcon: Boolean): PillFit {
    if (availablePx == null) return PillFit.ROOMY
    val content = textPx + if (hasIcon) iconPx + gapPx else 0
    return when {
        content + 2 * roomyPaddingPx <= availablePx -> PillFit.ROOMY
        content + 2 * tightPaddingPx <= availablePx -> PillFit.TIGHT
        hasIcon -> PillFit.ICON_ONLY
        else -> PillFit.ELLIPSIS
    }
}

private val PillIconSize = 20.dp
private val PillGap = 8.dp
private val PillPaddingRoomy = 16.dp
private val PillPaddingTight = 8.dp

/**
 * Icon + text pill (Back / Home / Menu, app shortcuts, "Add"). The label stays on one line: when the pill is too
 * narrow (large font scale, small screen) the padding tightens, then only the icon is shown.
 */
@Composable
fun PillLabel(text: String, icon: ImageVector? = null, color: Color = LocalContentColor.current) {
    val style = MaterialTheme.typography.labelLarge
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    BoxWithConstraints(contentAlignment = Alignment.Center) {
        val textPx = remember(text, style, density) { measurer.measure(text, style, maxLines = 1, softWrap = false).size.width }
        val fit = with(density) {
            pillFit(
                availablePx = if (constraints.hasBoundedWidth) constraints.maxWidth else null,
                textPx = textPx,
                iconPx = PillIconSize.roundToPx(),
                gapPx = PillGap.roundToPx(),
                roomyPaddingPx = PillPaddingRoomy.roundToPx(),
                tightPaddingPx = PillPaddingTight.roundToPx(),
                hasIcon = icon != null,
            )
        }
        val padding = if (fit == PillFit.ROOMY) PillPaddingRoomy else PillPaddingTight
        Row(
            Modifier.padding(horizontal = padding, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(PillGap, Alignment.CenterHorizontally),
        ) {
            if (icon != null) {
                Icon(
                    icon,
                    contentDescription = if (fit == PillFit.ICON_ONLY) text else null,
                    tint = color,
                    modifier = Modifier.size(PillIconSize),
                )
            }
            if (fit != PillFit.ICON_ONLY) {
                Text(
                    text,
                    style = style,
                    color = color,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

/** Primary 56dp accent pill (e.g. "Collega"). Shows a spinner instead of the label while [loading]. */
@Composable
fun PrimaryButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    loading: Boolean = false,
    tone: ButtonTone = ButtonTone.Accent,
) {
    GlassButton(
        onClick = onClick,
        modifier = modifier.heightIn(min = 56.dp),
        shape = RemotoShapes.Pill,
        tone = tone,
        enabled = enabled && !loading,
        haptic = HapticPattern.CONFIRM,
    ) {
        if (loading) {
            CircularProgressIndicator(Modifier.size(22.dp), color = LocalContentColor.current, strokeWidth = 2.5.dp)
        } else {
            Text(
                text,
                style = MaterialTheme.typography.titleMedium,
                color = LocalContentColor.current,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 12.dp),
            )
        }
    }
}

/** Small round glass icon button (back, settings, overflow). 48dp touch target. */
@Composable
fun GlassIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 48.dp,
    tone: ButtonTone = ButtonTone.Glass,
    haptic: HapticPattern? = HapticPattern.TAP,
) {
    GlassButton(
        onClick = onClick,
        modifier = modifier.size(size),
        shape = RemotoShapes.Pill,
        tone = tone,
        haptic = haptic,
        contentDescription = contentDescription,
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(22.dp))
    }
}

/** Dashed outline button (e.g. "Inserisci l'indirizzo IP a mano"). */
@Composable
fun DashedButton(text: String, icon: ImageVector?, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val colors = Remoto.colors
    val press = rememberPressState()
    val scale by animatedPressScale(press, 0.97f)
    val haptics = rememberHapticPlayer()
    Box(
        modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .defaultMinSize(minHeight = 60.dp)
            .drawBehind {
                val stroke = 1.5.dp.toPx()
                drawRoundRect(
                    color = colors.textSecondary.copy(alpha = 0.55f),
                    topLeft = androidx.compose.ui.geometry.Offset(stroke / 2, stroke / 2),
                    size = androidx.compose.ui.geometry.Size(size.width - stroke, size.height - stroke),
                    cornerRadius = CornerRadius(22.dp.toPx()),
                    style = Stroke(width = stroke, pathEffect = PathEffect.dashPathEffect(floatArrayOf(10.dp.toPx(), 7.dp.toPx()))),
                )
            }
            .pressTracking(press)
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, role = Role.Button) {
                haptics.play(HapticPattern.TAP)
                onClick()
            },
        contentAlignment = Alignment.Center,
    ) {
        PillLabel(text, icon, colors.textPrimary)
    }
}
