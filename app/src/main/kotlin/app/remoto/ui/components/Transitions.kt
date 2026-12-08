package app.remoto.ui.components

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith

/** Fade-out of the old content, in ms. */
internal const val SEQUENTIAL_FADE_OUT_MS = 90

/** Fade-in of the new content, in ms; it starts once the old content is gone. */
internal const val SEQUENTIAL_FADE_IN_MS = 220

/**
 * Content swap for [androidx.compose.animation.AnimatedContent] that never draws two layouts on top of each other:
 * the old content fades out first, then the new one fades in (instant with [reduce]). Size changes are clipped.
 */
fun AnimatedContentTransitionScope<*>.sequentialFade(reduce: Boolean): ContentTransform =
    if (reduce) {
        fadeIn(snap()) togetherWith fadeOut(snap()) using SizeTransform(clip = true) { _, _ -> snap() }
    } else {
        fadeIn(tween(SEQUENTIAL_FADE_IN_MS, delayMillis = SEQUENTIAL_FADE_OUT_MS)) togetherWith
            fadeOut(tween(SEQUENTIAL_FADE_OUT_MS)) using SizeTransform(clip = true)
    }
