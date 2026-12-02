package app.remoto.feature.system.notification

import android.Manifest
import android.app.Notification
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.widget.RemoteViews
import androidx.annotation.DrawableRes
import androidx.annotation.IdRes
import androidx.annotation.StringRes
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import app.remoto.MainActivity
import app.remoto.R
import app.remoto.core.data.settings.SettingsRepository
import app.remoto.di.ApplicationScope
import app.remoto.feature.system.QuickActionCodec
import app.remoto.feature.system.QuickActions
import app.remoto.feature.system.QuickFeedback
import app.remoto.feature.system.systemEntryPoint
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject
import javax.inject.Singleton

/** A button of the notification remote. [token] is its [QuickActionCodec] token. */
enum class NotificationButton(
    @param:IdRes @get:IdRes val viewId: Int,
    val token: String,
    @param:DrawableRes @get:DrawableRes val iconRes: Int,
    @param:StringRes @get:StringRes val labelRes: Int,
) {
    POWER(R.id.notif_power, QuickActionCodec.POWER_TOGGLE, R.drawable.ic_notif_power, R.string.quick_action_power),
    VOLUME_DOWN(R.id.notif_volume_down, QuickActionCodec.VOLUME_DOWN, R.drawable.ic_notif_volume_down, R.string.quick_action_volume_down),
    MUTE(R.id.notif_mute, QuickActionCodec.MUTE, R.drawable.ic_notif_mute, R.string.quick_action_mute),
    VOLUME_UP(R.id.notif_volume_up, QuickActionCodec.VOLUME_UP, R.drawable.ic_notif_volume_up, R.string.quick_action_volume_up),
    CHANNEL_DOWN(R.id.notif_channel_down, QuickActionCodec.CHANNEL_DOWN, R.drawable.ic_notif_channel_down, R.string.quick_action_channel_down),
    CHANNEL_UP(R.id.notif_channel_up, QuickActionCodec.CHANNEL_UP, R.drawable.ic_notif_channel_up, R.string.quick_action_channel_up),
    ;

    companion object {
        /** Collapsed view. */
        val COMPACT = listOf(VOLUME_DOWN, MUTE, VOLUME_UP)

        /** Expanded view. */
        val EXPANDED = listOf(POWER, CHANNEL_DOWN, CHANNEL_UP, VOLUME_DOWN, MUTE, VOLUME_UP)

        /** Tokens the notification receiver accepts (nothing else, no scenes). */
        val TOKENS: Set<String> = entries.map { it.token }.toSet()
    }
}

/**
 * The persistent "mini remote" notification. No foreground service: every button is a broadcast to
 * [RemoteNotificationReceiver], which connects on demand through [QuickActions] (first press after a while takes
 * ~0.5–1 s to connect; presses in a burst reuse the connection kept for the quick-action idle time). This keeps the
 * battery cost at zero while the remote is not used.
 */
object RemoteNotification {
    const val CHANNEL_ID = "remote"
    const val NOTIFICATION_ID = 6_001
    const val ACTION_COMMAND = "app.remoto.action.NOTIFICATION_COMMAND"
    const val EXTRA_TOKEN = "app.remoto.extra.QUICK_ACTION"

    fun ensureChannel(context: Context) {
        val channel = NotificationChannelCompat.Builder(CHANNEL_ID, NotificationManagerCompat.IMPORTANCE_LOW)
            .setName(context.getString(R.string.notification_channel_remote))
            .setDescription(context.getString(R.string.notification_channel_remote_desc))
            .setShowBadge(false)
            .setVibrationEnabled(false)
            .setSound(null, null)
            .build()
        NotificationManagerCompat.from(context).createNotificationChannel(channel)
    }

    /** Builds the notification for [tvName] (`null`: no TV yet); public on the lock screen when [onLockScreen]. */
    fun build(context: Context, tvName: String?, onLockScreen: Boolean): Notification {
        val title = tvName ?: context.getString(R.string.notification_channel_remote)
        val compact = remoteViews(context, R.layout.notification_remote_compact, NotificationButton.COMPACT)
        val expanded = remoteViews(context, R.layout.notification_remote_expanded, NotificationButton.EXPANDED)
        val open = PendingIntent.getActivity(
            context,
            0,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_quick_remote)
            .setColor(ContextCompat.getColor(context, R.color.system_accent))
            .setContentTitle(title)
            .setContentText(context.getString(R.string.notification_remote_text))
            .setContentIntent(open)
            .setStyle(NotificationCompat.DecoratedCustomViewStyle())
            .setCustomContentView(compact)
            .setCustomBigContentView(expanded)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setShowWhen(false)
            .setLocalOnly(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setVisibility(if (onLockScreen) NotificationCompat.VISIBILITY_PUBLIC else NotificationCompat.VISIBILITY_PRIVATE)
            .build()
    }

    /** The broadcast a [button] sends (explicit, immutable, one request code per button). */
    fun commandIntent(context: Context, button: NotificationButton): PendingIntent = PendingIntent.getBroadcast(
        context,
        REQUEST_BASE + button.ordinal,
        Intent(context, RemoteNotificationReceiver::class.java).setAction(ACTION_COMMAND).putExtra(EXTRA_TOKEN, button.token),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    /** Whether the app may post notifications (runtime permission on API 33+, and not blocked by the user). */
    fun canPost(context: Context): Boolean {
        val granted = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        return granted && NotificationManagerCompat.from(context).areNotificationsEnabled()
    }

    private fun remoteViews(context: Context, layout: Int, buttons: List<NotificationButton>) =
        RemoteViews(context.packageName, layout).apply {
            buttons.forEach { button ->
                setOnClickPendingIntent(button.viewId, commandIntent(context, button))
                setContentDescription(button.viewId, context.getString(button.labelRes))
            }
        }

    private const val REQUEST_BASE = 100
}

/** Shows / updates / removes the notification remote following the settings and the quick-action TV. */
@Singleton
class RemoteNotificationController @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val settings: SettingsRepository,
    private val quickActions: QuickActions,
    @param:ApplicationScope private val scope: CoroutineScope,
) {
    private data class Spec(val enabled: Boolean, val onLockScreen: Boolean, val tvName: String?)

    private val specs = combine(settings.settings, quickActions.target.map { it?.name }) { prefs, name ->
        Spec(prefs.remoteNotification, prefs.notificationOnLockScreen, name)
    }.distinctUntilChanged()

    /** Keeps the notification in sync for the life of the process. */
    fun start() {
        scope.launch {
            specs.collect { apply(it) }
        }
    }

    /** One-shot sync (e.g. after boot). */
    suspend fun refreshNow() {
        apply(specs.first())
    }

    private fun apply(spec: Spec) {
        try {
            val manager = NotificationManagerCompat.from(context)
            if (!spec.enabled || !RemoteNotification.canPost(context)) {
                manager.cancel(RemoteNotification.NOTIFICATION_ID)
                return
            }
            RemoteNotification.ensureChannel(context)
            @Suppress("MissingPermission") // checked by canPost
            manager.notify(RemoteNotification.NOTIFICATION_ID, RemoteNotification.build(context, spec.tvName, spec.onLockScreen))
        } catch (_: SecurityException) {
            // Permission revoked between the check and the call: nothing to show.
        }
    }
}

/** Receives the notification buttons (not exported) and runs them through [QuickActions]. */
class RemoteNotificationReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != RemoteNotification.ACTION_COMMAND) return
        val action = QuickActionCodec.decode(
            intent.getStringExtra(RemoteNotification.EXTRA_TOKEN),
            allowed = NotificationButton.TOKENS,
            allowScenes = false,
        ) ?: return
        val app = context.applicationContext
        val pending = goAsync()
        val deps = systemEntryPoint(app)
        // QuickActions runs in the application scope; we only wait for it (bounded) to keep the process alive.
        deps.applicationScope().launch {
            try {
                withTimeoutOrNull(RECEIVER_BUDGET_MS) { deps.quickActions().perform(action) }?.let { QuickFeedback.show(app, it) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
            } finally {
                pending.finish()
            }
        }
    }

    private companion object {
        const val RECEIVER_BUDGET_MS = 20_000L
    }
}

/** Puts the notification remote back after a reboot or an app update (not exported; system broadcasts only). */
class RemoteNotificationBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val pending = goAsync()
        val deps = systemEntryPoint(context)
        deps.applicationScope().launch {
            try {
                withTimeoutOrNull(5_000) { deps.notificationController().refreshNow() }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
            } finally {
                pending.finish()
            }
        }
    }
}
