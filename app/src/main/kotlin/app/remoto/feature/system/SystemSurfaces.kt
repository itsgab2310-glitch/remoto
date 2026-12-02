package app.remoto.feature.system

import android.content.Context
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.updateAll
import app.remoto.core.data.macro.MacroRepository
import app.remoto.di.ApplicationScope
import app.remoto.feature.system.notification.RemoteNotificationController
import app.remoto.feature.system.shortcut.DynamicShortcutsUpdater
import app.remoto.feature.system.widget.RemoteWidget
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Refreshes placed widgets when what they show changes while no Glance session is running (e.g. the app connects
 * to the TV hours after the widget was last drawn). Cheap no-op when no widget is placed.
 */
@Singleton
class WidgetRefresher @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val quickActions: QuickActions,
    private val macros: MacroRepository,
    @param:ApplicationScope private val scope: CoroutineScope,
) {
    @OptIn(FlowPreview::class)
    fun start() {
        scope.launch {
            combine(quickActions.status, macros.macros) { status, scenes -> status to scenes.map { it.id to it.name } }
                .distinctUntilChanged()
                .drop(1) // the first value is what the widget already shows
                .debounce(DEBOUNCE_MS)
                .collect { refresh() }
        }
    }

    private suspend fun refresh() {
        try {
            if (GlanceAppWidgetManager(context).getGlanceIds(RemoteWidget::class.java).isNotEmpty()) RemoteWidget().updateAll(context)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Best effort: the launcher may be restarting.
        }
    }

    private companion object {
        const val DEBOUNCE_MS = 750L
    }
}

/** Starts the process-lifetime syncs of the system surfaces (called once from the Application). */
@Singleton
class SystemSurfaces @Inject constructor(
    private val notification: RemoteNotificationController,
    private val shortcuts: DynamicShortcutsUpdater,
    private val widgets: WidgetRefresher,
) {
    fun start() {
        notification.start()
        shortcuts.start()
        widgets.start()
    }
}
