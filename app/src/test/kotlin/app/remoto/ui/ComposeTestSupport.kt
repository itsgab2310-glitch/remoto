package app.remoto.ui

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.test.core.app.ApplicationProvider
import app.remoto.ui.theme.RemotoTheme

/** Resolves strings in the test locale, so assertions do not depend on the language. */
fun str(@StringRes id: Int, vararg args: Any): String =
    ApplicationProvider.getApplicationContext<Context>().getString(id, *args)

/** Sets [content] inside the app theme (animations on: they must not stall the tests). */
fun ComposeContentTestRule.setThemed(reduceMotion: Boolean = false, content: @Composable () -> Unit) {
    setContent { RemotoTheme(reduceMotion = reduceMotion) { content() } }
}
