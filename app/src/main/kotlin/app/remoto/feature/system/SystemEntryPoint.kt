package app.remoto.feature.system

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import app.remoto.core.connection.TvSessionManager
import app.remoto.core.data.TvRepository
import app.remoto.core.data.macro.MacroRepository
import app.remoto.core.data.settings.SettingsRepository
import app.remoto.di.ApplicationScope
import app.remoto.feature.system.notification.RemoteNotificationController
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope

/**
 * Hilt singletons for the system surfaces that Hilt cannot inject directly (Glance widget and its action callbacks,
 * broadcast receivers using `goAsync`).
 */
@EntryPoint
@InstallIn(SingletonComponent::class)
interface SystemEntryPoint {
    fun quickActions(): QuickActions
    fun sessionManager(): TvSessionManager
    fun tvRepository(): TvRepository
    fun macroRepository(): MacroRepository
    fun settingsRepository(): SettingsRepository
    fun notificationController(): RemoteNotificationController

    @ApplicationScope
    fun applicationScope(): CoroutineScope
}

/** The [SystemEntryPoint] of the application [context] belongs to. */
fun systemEntryPoint(context: Context): SystemEntryPoint =
    EntryPointAccessors.fromApplication(context.applicationContext, SystemEntryPoint::class.java)

/** Short feedback for surfaces without UI of their own: a toast for failures, nothing on success. */
object QuickFeedback {
    fun show(context: Context, result: QuickResult) {
        if (result !is QuickResult.Failed) return
        val app = context.applicationContext
        Handler(Looper.getMainLooper()).post {
            Toast.makeText(app, app.getString(result.error.messageRes), Toast.LENGTH_SHORT).show()
        }
    }
}
