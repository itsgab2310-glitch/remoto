package app.remoto

import android.annotation.SuppressLint
import android.graphics.Color
import android.content.Intent
import android.os.Bundle
import android.view.KeyEvent
import android.view.animation.AccelerateInterpolator
import android.view.animation.DecelerateInterpolator
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.core.splashscreen.SplashScreenViewProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.remoto.core.data.settings.AppSettings
import app.remoto.core.data.settings.SettingsRepository
import app.remoto.core.haptics.Haptics
import app.remoto.core.haptics.LocalHaptics
import app.remoto.core.input.VolumeKeyRouter
import app.remoto.feature.system.shortcut.LaunchRequests
import app.remoto.navigation.RemotoNavHost
import app.remoto.navigation.StartViewModel
import app.remoto.ui.components.LocalOptionalHaptics
import app.remoto.ui.theme.Remoto
import app.remoto.ui.theme.RemotoTheme
import app.remoto.ui.theme.isReduceMotionEnabled
import app.remoto.ui.theme.remotoBackground
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

/** Single activity: hosts the navigation graph and routes the phone's volume keys to the TV. */
@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    @Inject lateinit var volumeKeyRouter: VolumeKeyRouter

    @Inject lateinit var haptics: Haptics

    @Inject lateinit var settingsRepository: SettingsRepository

    private val startViewModel: StartViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        // Splash: the TV "turns on" (Android 12+) and stays until the start destination is known.
        val splash = installSplashScreen()
        splash.setKeepOnScreenCondition { startViewModel.startRoute.value == null }
        splash.setOnExitAnimationListener(::playSplashExit)
        super.onCreate(savedInstanceState)
        // Launcher shortcuts ("Comando vocale"): only the fixed actions are honoured, extras are ignored.
        if (savedInstanceState == null) LaunchRequests.handle(intent?.action)
        // Always-dark UI: light system bar icons on a transparent bar.
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        setContent {
            val settings by settingsRepository.settings.collectAsStateWithLifecycle(AppSettings())
            RemotoTheme(skin = settings.themeSkin, accentArgb = settings.accentColor) {
                CompositionLocalProvider(LocalHaptics provides haptics, LocalOptionalHaptics provides haptics) {
                    Box(Modifier.fillMaxSize().remotoBackground(Remoto.colors)) {
                        val startRoute by startViewModel.startRoute.collectAsStateWithLifecycle()
                        startRoute?.let { RemotoNavHost(it) }
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        LaunchRequests.handle(intent.action)
    }

    /** Zooms the TV toward the user while the splash fades into the app (skipped with animations off). */
    private fun playSplashExit(provider: SplashScreenViewProvider) {
        if (isReduceMotionEnabled()) {
            provider.remove()
            return
        }
        val icon = runCatching { provider.iconView }.getOrNull()
        icon?.animate()
            ?.scaleX(SPLASH_EXIT_SCALE)
            ?.scaleY(SPLASH_EXIT_SCALE)
            ?.alpha(0f)
            ?.setDuration(SPLASH_EXIT_MS)
            ?.setInterpolator(AccelerateInterpolator())
            ?.start()
        provider.view.animate()
            .alpha(0f)
            .setStartDelay(SPLASH_EXIT_MS / 3)
            .setDuration(SPLASH_EXIT_MS)
            .setInterpolator(DecelerateInterpolator())
            .withEndAction { provider.remove() }
            .start()
    }

    // Activity.dispatchKeyEvent is public platform API; androidx.core's ComponentActivity only re-declares it with a
    // library-group restriction, which lint reports as a false positive.
    @SuppressLint("RestrictedApi")
    override fun dispatchKeyEvent(event: KeyEvent): Boolean =
        volumeKeyRouter.onKeyEvent(event.keyCode, event.action, event.repeatCount, event.eventTime) ||
            super.dispatchKeyEvent(event)

    private companion object {
        const val SPLASH_EXIT_MS = 300L
        const val SPLASH_EXIT_SCALE = 1.6f
    }
}
