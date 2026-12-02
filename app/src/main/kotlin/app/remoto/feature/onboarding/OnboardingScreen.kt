package app.remoto.feature.onboarding

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.remoto.R
import app.remoto.core.data.settings.SettingsRepository
import app.remoto.ui.components.PrimaryButton
import app.remoto.ui.theme.Remoto
import app.remoto.ui.theme.RemotoColors
import app.remoto.ui.theme.RemotoTheme
import app.remoto.ui.theme.remotoBackground
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.launch
import javax.inject.Inject
import kotlin.math.absoluteValue

/** Marks the onboarding as seen. */
@HiltViewModel
class OnboardingViewModel @Inject constructor(private val settings: SettingsRepository) : ViewModel() {
    fun finish(then: () -> Unit) {
        viewModelScope.launch {
            settings.setOnboardingDone(true)
            then()
        }
    }
}

private enum class OnboardingPage(val titleRes: Int, val bodyRes: Int) {
    REMOTE(R.string.onboarding_1_title, R.string.onboarding_1_body),
    FIND(R.string.onboarding_2_title, R.string.onboarding_2_body),
    MAGIC(R.string.onboarding_3_title, R.string.onboarding_3_body),
}

/**
 * Three animated intro pages shown once, before the brand picker. Skippable at any time; [onFinish] is called by
 * "Salta" and by the last page's button. Illustrations are Compose-drawn and stand still with reduced motion.
 */
@Composable
fun OnboardingScreen(onFinish: () -> Unit, modifier: Modifier = Modifier) {
    val colors = Remoto.colors
    val pages = OnboardingPage.entries
    val pager = rememberPagerState { pages.size }
    val scope = rememberCoroutineScope()
    val reduce = Remoto.reduceMotion
    Box(modifier.fillMaxSize().remotoBackground(colors), contentAlignment = Alignment.TopCenter) {
        Column(
            Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).widthIn(max = 560.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 8.dp), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = onFinish, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.setup_skip), color = colors.textSecondary)
                }
            }
            HorizontalPager(pager, Modifier.weight(1f).fillMaxWidth()) { index ->
                val page = pages[index]
                val offset = (pager.currentPage - index + pager.currentPageOffsetFraction).absoluteValue.coerceIn(0f, 1f)
                Column(
                    Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 28.dp)
                        .graphicsLayer {
                            if (!reduce) {
                                alpha = 1f - offset * 0.6f
                                val s = 1f - offset * 0.08f
                                scaleX = s
                                scaleY = s
                            }
                        },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(20.dp, Alignment.CenterVertically),
                ) {
                    Illustration(page, active = pager.currentPage == index, modifier = Modifier.fillMaxWidth(0.8f).widthIn(max = 320.dp).aspectRatio(1.1f))
                    Text(
                        stringResource(page.titleRes),
                        style = MaterialTheme.typography.headlineMedium,
                        color = colors.textPrimary,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.semantics { heading() },
                    )
                    Text(stringResource(page.bodyRes), style = MaterialTheme.typography.bodyLarge, color = colors.textSecondary, textAlign = TextAlign.Center)
                }
            }
            val pageLabel = stringResource(R.string.onboarding_page, pager.currentPage + 1, pages.size)
            Row(
                Modifier.padding(vertical = 16.dp).semantics { stateDescription = pageLabel },
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                pages.indices.forEach { i ->
                    val width by animateFloatAsState(if (pager.currentPage == i) 24f else 8f, label = "dot")
                    Box(
                        Modifier
                            .size(width = width.dp, height = 8.dp)
                            .clearAndSetSemantics { }
                            .padding(0.dp)
                            .then(Modifier),
                    ) {
                        Canvas(Modifier.fillMaxSize()) {
                            drawRoundRect(
                                if (pager.currentPage == i) colors.accent else colors.glassStrong,
                                cornerRadius = CornerRadius(size.height / 2),
                            )
                        }
                    }
                }
            }
            val last = pager.currentPage == pages.lastIndex
            PrimaryButton(
                stringResource(if (last) R.string.onboarding_start else R.string.onboarding_next),
                onClick = {
                    if (last) onFinish() else scope.launch { if (reduce) pager.scrollToPage(pager.currentPage + 1) else pager.animateScrollToPage(pager.currentPage + 1) }
                },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 16.dp),
            )
        }
    }
}

@Composable
private fun Illustration(page: OnboardingPage, active: Boolean, modifier: Modifier) {
    val colors = Remoto.colors
    val animate = active && !Remoto.reduceMotion
    val t = if (animate) {
        rememberInfiniteTransition(label = "ill").animateFloat(0f, 1f, infiniteRepeatable(tween(2_400, easing = LinearEasing), RepeatMode.Restart), label = "t").value
    } else {
        0.35f
    }
    val breath = if (animate) {
        rememberInfiniteTransition(label = "breath").animateFloat(0f, 1f, infiniteRepeatable(tween(1_600, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "b").value
    } else {
        0.5f
    }
    Canvas(modifier.clearAndSetSemantics { }) {
        glow(colors.accent, 0.22f + 0.12f * breath)
        when (page) {
            OnboardingPage.REMOTE -> drawPhoneRemote(colors, t)
            OnboardingPage.FIND -> drawRadar(colors, t)
            OnboardingPage.MAGIC -> drawMagic(colors, t, breath)
        }
    }
}

private fun DrawScope.glow(color: Color, alpha: Float) {
    drawCircle(Brush.radialGradient(listOf(color.copy(alpha = alpha), Color.Transparent), center = center, radius = size.minDimension * 0.55f), radius = size.minDimension * 0.55f)
}

private fun DrawScope.glassRect(colors: RemotoColors, topLeft: Offset, size: Size, radius: Float, border: Color = colors.glassBorder.copy(alpha = 0.6f)) {
    drawRoundRect(Color.White.copy(alpha = 0.07f), topLeft, size, CornerRadius(radius))
    drawRoundRect(border, topLeft, size, CornerRadius(radius), style = Stroke(1.5f))
}

/** Phone with a D-pad sending waves to a TV. */
private fun DrawScope.drawPhoneRemote(colors: RemotoColors, t: Float) {
    val w = size.width
    val h = size.height
    // TV top-right.
    glassRect(colors, Offset(w * 0.42f, h * 0.10f), Size(w * 0.52f, h * 0.34f), w * 0.04f)
    drawRoundRect(colors.accent.copy(alpha = 0.25f + 0.2f * (1 - t)), Offset(w * 0.45f, h * 0.13f), Size(w * 0.46f, h * 0.28f), CornerRadius(w * 0.025f))
    // Phone bottom-left.
    val pTop = Offset(w * 0.10f, h * 0.36f)
    val pSize = Size(w * 0.30f, h * 0.56f)
    glassRect(colors, pTop, pSize, w * 0.05f, border = Color.White.copy(alpha = 0.25f))
    val dCenter = Offset(pTop.x + pSize.width / 2, pTop.y + pSize.height * 0.38f)
    drawCircle(Color.White.copy(alpha = 0.08f), radius = pSize.width * 0.36f, center = dCenter)
    drawCircle(colors.accent, radius = pSize.width * 0.13f, center = dCenter)
    repeat(3) { i ->
        drawRoundRect(Color.White.copy(alpha = 0.12f), Offset(pTop.x + pSize.width * (0.12f + i * 0.27f), pTop.y + pSize.height * 0.74f), Size(pSize.width * 0.2f, pSize.height * 0.07f), CornerRadius(20f))
    }
    // Waves from phone to TV.
    val from = Offset(pTop.x + pSize.width * 0.8f, pTop.y)
    repeat(3) { i ->
        val p = (t + i / 3f) % 1f
        drawArc(
            colors.accent.copy(alpha = 0.7f * (1 - p)),
            startAngle = -80f,
            sweepAngle = 60f,
            useCenter = false,
            topLeft = Offset(from.x - p * w * 0.3f, from.y - p * w * 0.3f),
            size = Size(p * w * 0.6f, p * w * 0.6f),
            style = Stroke(3f, cap = StrokeCap.Round),
        )
    }
}

/** TV with a radar sweep and a small house: found locally, nothing leaves home. */
private fun DrawScope.drawRadar(colors: RemotoColors, t: Float) {
    val c = center
    val r = size.minDimension * 0.42f
    repeat(3) { i -> drawCircle(Color.White.copy(alpha = 0.10f), radius = r * (i + 1) / 3f, center = c, style = Stroke(1.5f)) }
    rotate(t * 360f, c) {
        drawArc(
            Brush.sweepGradient(listOf(Color.Transparent, colors.accent.copy(alpha = 0.45f)), center = c),
            startAngle = -60f,
            sweepAngle = 60f,
            useCenter = true,
            topLeft = Offset(c.x - r, c.y - r),
            size = Size(r * 2, r * 2),
        )
    }
    // TV blip.
    val tv = Offset(c.x + r * 0.45f, c.y - r * 0.35f)
    glassRect(colors, Offset(tv.x - r * 0.22f, tv.y - r * 0.14f), Size(r * 0.44f, r * 0.28f), r * 0.05f, border = colors.accent)
    // House in the middle.
    val house = Path().apply {
        moveTo(c.x - r * 0.18f, c.y + r * 0.02f)
        lineTo(c.x, c.y - r * 0.16f)
        lineTo(c.x + r * 0.18f, c.y + r * 0.02f)
        lineTo(c.x + r * 0.18f, c.y + r * 0.2f)
        lineTo(c.x - r * 0.18f, c.y + r * 0.2f)
        close()
    }
    drawPath(house, Color.White.copy(alpha = 0.12f))
    drawPath(house, colors.textPrimary.copy(alpha = 0.8f), style = Stroke(3f))
}

/** Swipe trail, scene play button and mic ring. */
private fun DrawScope.drawMagic(colors: RemotoColors, t: Float, breath: Float) {
    val w = size.width
    val h = size.height
    // Touchpad with a swipe trail.
    glassRect(colors, Offset(w * 0.06f, h * 0.12f), Size(w * 0.5f, h * 0.5f), w * 0.05f)
    val y = h * 0.37f
    val x = w * 0.14f + t * w * 0.32f
    for (i in 0..6) {
        drawCircle(colors.accent.copy(alpha = (0.5f - i * 0.07f).coerceAtLeast(0f)), radius = w * 0.03f, center = Offset((x - i * w * 0.025f).coerceAtLeast(w * 0.1f), y))
    }
    // Scene play button.
    val play = Offset(w * 0.75f, h * 0.30f)
    drawCircle(colors.accent, radius = w * 0.1f, center = play)
    val tri = Path().apply {
        moveTo(play.x - w * 0.03f, play.y - w * 0.045f)
        lineTo(play.x + w * 0.05f, play.y)
        lineTo(play.x - w * 0.03f, play.y + w * 0.045f)
        close()
    }
    drawPath(tri, colors.onAccent)
    // Mic with pulsing ring.
    val mic = Offset(w * 0.62f, h * 0.76f)
    drawCircle(colors.accent.copy(alpha = 0.5f * (1 - breath)), radius = w * (0.09f + 0.06f * breath), center = mic, style = Stroke(3f))
    drawCircle(Color.White.copy(alpha = 0.12f), radius = w * 0.08f, center = mic)
    drawRoundRect(colors.textPrimary, Offset(mic.x - w * 0.02f, mic.y - w * 0.05f), Size(w * 0.04f, w * 0.07f), CornerRadius(w * 0.02f))
    drawLine(colors.textPrimary, Offset(mic.x, mic.y + w * 0.035f), Offset(mic.x, mic.y + w * 0.055f), strokeWidth = 4f, cap = StrokeCap.Round)
}

@Preview(name = "Onboarding", widthDp = 390, heightDp = 844)
@Composable
private fun OnboardingPreview() {
    RemotoTheme { OnboardingScreen(onFinish = {}) }
}
