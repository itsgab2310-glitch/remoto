package app.remoto.feature.system.widget

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.glance.ColorFilter
import androidx.glance.GlanceId
import androidx.glance.GlanceModifier
import androidx.glance.Image
import androidx.glance.ImageProvider
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.action.ActionParameters
import androidx.glance.action.actionParametersOf
import androidx.glance.action.actionStartActivity
import androidx.glance.action.clickable
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.ActionCallback
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.provideContent
import androidx.glance.background
import androidx.glance.layout.Alignment
import androidx.glance.layout.Box
import androidx.glance.layout.Column
import androidx.glance.layout.Row
import androidx.glance.layout.RowScope
import androidx.glance.layout.Spacer
import androidx.glance.layout.fillMaxSize
import androidx.glance.layout.fillMaxWidth
import androidx.glance.layout.height
import androidx.glance.layout.padding
import androidx.glance.layout.size
import androidx.glance.layout.width
import androidx.glance.semantics.contentDescription
import androidx.glance.semantics.semantics
import androidx.glance.text.FontWeight
import androidx.glance.text.Text
import androidx.glance.text.TextStyle
import androidx.glance.unit.ColorProvider
import app.remoto.MainActivity
import app.remoto.R
import app.remoto.core.model.Macro
import app.remoto.core.model.PowerState
import app.remoto.feature.system.QuickActionCodec
import app.remoto.feature.system.QuickFeedback
import app.remoto.feature.system.QuickStatus
import app.remoto.feature.system.pickQuickScenes
import app.remoto.feature.system.systemEntryPoint
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import app.remoto.core.model.ConnectionState

/** What the widget renders. */
data class RemoteWidgetState(val status: QuickStatus = QuickStatus(), val scenes: List<Macro> = emptyList())

/**
 * Home screen remote (Glance). Resizable: small = power + mute; medium adds volume and channels; large adds up to
 * [MAX_SCENES] scenes. Acts on the quick-action TV (selected / most recent) through [QuickActionCallback].
 */
class RemoteWidget : GlanceAppWidget() {

    override val sizeMode = SizeMode.Responsive(setOf(SMALL, MEDIUM, LARGE))

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val deps = systemEntryPoint(context)
        val quickActions = deps.quickActions()
        val flow = combine(quickActions.status, deps.macroRepository().macros, deps.settingsRepository().recentMacroIds) { status, macros, recent ->
            RemoteWidgetState(status, pickQuickScenes(macros, recent, MAX_SCENES))
        }
        val initial = withTimeoutOrNull(INITIAL_LOAD_MS) { flow.first() } ?: RemoteWidgetState()
        provideContent {
            val state by flow.collectAsState(initial)
            WidgetContent(state)
        }
    }

    companion object {
        const val MAX_SCENES = 3
        private const val INITIAL_LOAD_MS = 2_000L
        val SMALL = DpSize(110.dp, 40.dp)
        val MEDIUM = DpSize(250.dp, 100.dp)
        val LARGE = DpSize(250.dp, 170.dp)
    }
}

/** Registers [RemoteWidget] with the launcher. */
class RemoteWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget: GlanceAppWidget = RemoteWidget()
}

/** Runs the action whose [QuickActionCodec] token is in [KEY] (strict allow-list), toasting failures. */
class QuickActionCallback : ActionCallback {
    override suspend fun onAction(context: Context, glanceId: GlanceId, parameters: ActionParameters) {
        val action = QuickActionCodec.decode(parameters[KEY]) ?: return
        val result = systemEntryPoint(context).quickActions().perform(action)
        QuickFeedback.show(context, result)
    }

    companion object {
        val KEY = ActionParameters.Key<String>("quick_action")
    }
}

private val Accent = ColorProvider(Color(0xFF8FA2FF))
private val TextPrimary = ColorProvider(Color(0xFFF2F4FA))
private val TextSecondary = ColorProvider(Color(0xFFA3AAC0))

@Composable
private fun WidgetContent(state: RemoteWidgetState) {
    val size = LocalSize.current
    val large = size.height >= RemoteWidget.LARGE.height && size.width >= RemoteWidget.LARGE.width
    val medium = large || (size.height >= RemoteWidget.MEDIUM.height && size.width >= RemoteWidget.MEDIUM.width)
    Column(
        GlanceModifier.fillMaxSize().background(ImageProvider(R.drawable.widget_background)).padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (medium) {
            Header(state.status)
            Spacer(GlanceModifier.height(8.dp))
        }
        Row(GlanceModifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            QuickButton(R.drawable.ic_quick_power, R.string.quick_action_power, QuickActionCodec.POWER_TOGGLE, highlighted = state.status.isOn)
            Gap()
            QuickButton(R.drawable.ic_quick_mute, R.string.quick_action_mute, QuickActionCodec.MUTE, highlighted = state.status.muted == true)
            if (medium) {
                Gap()
                QuickButton(R.drawable.ic_quick_volume_down, R.string.quick_action_volume_down, QuickActionCodec.VOLUME_DOWN)
                Gap()
                QuickButton(R.drawable.ic_quick_volume_up, R.string.quick_action_volume_up, QuickActionCodec.VOLUME_UP)
                Gap()
                QuickButton(R.drawable.ic_quick_channel_down, R.string.quick_action_channel_down, QuickActionCodec.CHANNEL_DOWN)
                Gap()
                QuickButton(R.drawable.ic_quick_channel_up, R.string.quick_action_channel_up, QuickActionCodec.CHANNEL_UP)
            }
        }
        if (large && state.scenes.isNotEmpty()) {
            Spacer(GlanceModifier.height(8.dp))
            Row(GlanceModifier.fillMaxWidth()) {
                state.scenes.forEachIndexed { index, scene ->
                    if (index > 0) Gap()
                    SceneChip(scene)
                }
            }
        }
    }
}

private val QuickStatus.isOn: Boolean get() = isConnected && power != PowerState.STANDBY

@Composable
private fun Header(status: QuickStatus) {
    val context = LocalContext.current
    val statusText = when {
        status.device == null -> context.getString(R.string.quick_no_tv)
        status.isConnected && status.power == PowerState.STANDBY -> context.getString(R.string.quick_status_off)
        status.isConnected -> context.getString(R.string.quick_status_connected)
        status.connection == ConnectionState.Connecting -> context.getString(R.string.quick_status_connecting)
        else -> context.getString(R.string.quick_status_idle)
    }
    val openLabel = context.getString(R.string.quick_action_open_app)
    Row(
        GlanceModifier.fillMaxWidth().clickable(actionStartActivity<MainActivity>()).semantics { contentDescription = openLabel },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Image(ImageProvider(R.drawable.ic_quick_tv), contentDescription = null, modifier = GlanceModifier.size(16.dp), colorFilter = ColorFilter.tint(Accent))
        Spacer(GlanceModifier.width(6.dp))
        Text(
            status.device?.name ?: context.getString(R.string.widget_label),
            style = TextStyle(color = TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium),
            maxLines = 1,
        )
        Spacer(GlanceModifier.width(6.dp))
        Text(statusText, style = TextStyle(color = TextSecondary, fontSize = 11.sp), maxLines = 1)
    }
}

@Composable
private fun RowScope.Gap() = Spacer(GlanceModifier.width(6.dp))

@Composable
private fun RowScope.QuickButton(icon: Int, label: Int, token: String, highlighted: Boolean = false) {
    val description = LocalContext.current.getString(label)
    Box(
        GlanceModifier
            .defaultWeight()
            .height(44.dp)
            .background(ImageProvider(if (highlighted) R.drawable.widget_button_active else R.drawable.widget_button))
            .clickable(actionRunCallback<QuickActionCallback>(actionParametersOf(QuickActionCallback.KEY to token)))
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Image(
            ImageProvider(icon),
            contentDescription = description,
            modifier = GlanceModifier.size(22.dp),
            colorFilter = ColorFilter.tint(if (highlighted) ColorProvider(Color(0xFF1A1E2B)) else Accent),
        )
    }
}

@Composable
private fun RowScope.SceneChip(scene: Macro) {
    val description = LocalContext.current.getString(R.string.quick_action_run_scene, scene.name)
    Row(
        GlanceModifier
            .defaultWeight()
            .height(40.dp)
            .background(ImageProvider(R.drawable.widget_button))
            .padding(horizontal = 8.dp)
            .clickable(actionRunCallback<QuickActionCallback>(actionParametersOf(QuickActionCallback.KEY to QuickActionCodec.scene(scene.id))))
            .semantics { contentDescription = description },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Image(ImageProvider(R.drawable.ic_quick_scene), contentDescription = null, modifier = GlanceModifier.size(16.dp), colorFilter = ColorFilter.tint(Accent))
        Spacer(GlanceModifier.width(4.dp))
        Text(scene.name, style = TextStyle(color = TextPrimary, fontSize = 12.sp), maxLines = 1)
    }
}
