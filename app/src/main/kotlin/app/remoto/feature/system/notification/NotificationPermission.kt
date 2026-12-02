package app.remoto.feature.system.notification

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.content.ContextCompat
import app.remoto.R

/**
 * The "Telecomando nelle notifiche" switch handler. Turning it on on API 33+ without the POST_NOTIFICATIONS
 * permission first explains why, then asks; if the user refuses, the setting stays off and a dialog says how to
 * allow it later. Turning it off never asks anything.
 */
@Composable
fun rememberRemoteNotificationToggle(setEnabled: (Boolean) -> Unit): (Boolean) -> Unit {
    val context = LocalContext.current
    val currentSet by rememberUpdatedState(setEnabled)
    var showRationale by rememberSaveable { mutableStateOf(false) }
    var showDenied by rememberSaveable { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        currentSet(granted)
        if (!granted) showDenied = true
    }

    if (showRationale) {
        AlertDialog(
            onDismissRequest = { showRationale = false },
            title = { Text(stringResource(R.string.settings_notification_rationale_title)) },
            text = { Text(stringResource(R.string.settings_notification_rationale)) },
            confirmButton = {
                TextButton(onClick = {
                    showRationale = false
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
                }) { Text(stringResource(R.string.action_continue)) }
            },
            dismissButton = { TextButton(onClick = { showRationale = false }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
    if (showDenied) {
        AlertDialog(
            onDismissRequest = { showDenied = false },
            text = { Text(stringResource(R.string.settings_notification_denied)) },
            confirmButton = { TextButton(onClick = { showDenied = false }) { Text(stringResource(android.R.string.ok)) } },
        )
    }

    return { enabled ->
        val needsPermission = enabled &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        if (needsPermission) showRationale = true else currentSet(enabled)
    }
}
