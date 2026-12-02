package app.remoto.feature.system

import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import androidx.core.app.NotificationCompat
import androidx.test.core.app.ApplicationProvider
import app.remoto.R
import app.remoto.feature.system.notification.NotificationButton
import app.remoto.feature.system.notification.RemoteNotification
import app.remoto.feature.system.shortcut.LaunchRequests
import app.remoto.feature.system.shortcut.ShortcutIntents
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class RemoteNotificationTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun `button sets match the compact and expanded layouts`() {
        assertThat(NotificationButton.COMPACT)
            .containsExactly(NotificationButton.VOLUME_DOWN, NotificationButton.MUTE, NotificationButton.VOLUME_UP).inOrder()
        assertThat(NotificationButton.EXPANDED).hasSize(6)
        assertThat(NotificationButton.EXPANDED).containsAtLeastElementsIn(NotificationButton.COMPACT)
        assertThat(NotificationButton.EXPANDED).contains(NotificationButton.POWER)
        // Every button decodes to a command through the notification allow-list.
        NotificationButton.entries.forEach {
            assertThat(QuickActionCodec.decode(it.token, NotificationButton.TOKENS, allowScenes = false)).isNotNull()
        }
    }

    @Test
    fun `ongoing, silent, custom remote with the TV name`() {
        val notification = RemoteNotification.build(context, "Soggiorno", onLockScreen = true)
        assertThat(notification.channelId).isEqualTo(RemoteNotification.CHANNEL_ID)
        assertThat(notification.flags and Notification.FLAG_ONGOING_EVENT).isNotEqualTo(0)
        assertThat(notification.extras.getString(Notification.EXTRA_TITLE)).isEqualTo("Soggiorno")
        assertThat(notification.contentView).isNotNull()
        assertThat(notification.bigContentView).isNotNull()
        assertThat(notification.contentView.layoutId).isEqualTo(R.layout.notification_remote_compact)
        assertThat(notification.bigContentView.layoutId).isEqualTo(R.layout.notification_remote_expanded)
        assertThat(notification.contentIntent).isNotNull()
        // No standard action buttons: the remote is the custom content.
        assertThat(notification.actions).isNull()
    }

    @Test
    fun `lock screen visibility follows the setting`() {
        assertThat(RemoteNotification.build(context, "TV", onLockScreen = true).visibility).isEqualTo(NotificationCompat.VISIBILITY_PUBLIC)
        assertThat(RemoteNotification.build(context, "TV", onLockScreen = false).visibility).isEqualTo(NotificationCompat.VISIBILITY_PRIVATE)
        assertThat(RemoteNotification.build(context, null, onLockScreen = false).extras.getString(Notification.EXTRA_TITLE))
            .isEqualTo(context.getString(R.string.notification_channel_remote))
    }

    @Test
    fun `button intents are explicit broadcasts to the receiver`() {
        NotificationButton.entries.forEach { button ->
            val pending = shadowOf(RemoteNotification.commandIntent(context, button))
            assertThat(pending.isBroadcast).isTrue()
            assertThat(pending.savedIntent.component?.className).endsWith("RemoteNotificationReceiver")
            assertThat(pending.savedIntent.action).isEqualTo(RemoteNotification.ACTION_COMMAND)
            assertThat(pending.savedIntent.getStringExtra(RemoteNotification.EXTRA_TOKEN)).isEqualTo(button.token)
        }
    }

    @Test
    fun `channel is low importance`() {
        RemoteNotification.ensureChannel(context)
        val manager = context.getSystemService(NotificationManager::class.java)
        assertThat(manager.getNotificationChannel(RemoteNotification.CHANNEL_ID).importance).isEqualTo(NotificationManager.IMPORTANCE_LOW)
    }

    @Test
    fun `voice launch request is set once and consumed`() {
        LaunchRequests.consumeVoice()
        LaunchRequests.handle("android.intent.action.MAIN")
        assertThat(LaunchRequests.voice.value).isFalse()
        LaunchRequests.handle(ShortcutIntents.ACTION_VOICE)
        assertThat(LaunchRequests.voice.value).isTrue()
        LaunchRequests.consumeVoice()
        assertThat(LaunchRequests.voice.value).isFalse()
    }
}
