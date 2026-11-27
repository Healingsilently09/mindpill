package com.mindpill.app.ui.components

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.app.ActivityCompat
import com.mindpill.app.util.Permissions

/**
 * Returns an action that asks for POST_NOTIFICATIONS on Android 13+.
 * If the user already declined and Android will no longer show the dialog,
 * it opens MindPill's notification settings instead. Does nothing below Android 13.
 */
@Composable
fun rememberNotificationPermissionRequest(onResult: (Boolean) -> Unit): () -> Unit {
    val context = LocalContext.current
    val latestOnResult by rememberUpdatedState(onResult)
    var deniedOnce by rememberSaveable { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (!granted) deniedOnce = true
        latestOnResult(granted)
    }
    return {
        if (Permissions.needsNotificationPermission) {
            val activity = context.findActivity()
            val dialogBlocked = deniedOnce && activity != null &&
                !ActivityCompat.shouldShowRequestPermissionRationale(activity, Permissions.NOTIFICATION_PERMISSION)
            if (dialogBlocked) {
                context.startActivity(Permissions.notificationSettingsIntent(context))
            } else {
                launcher.launch(Permissions.NOTIFICATION_PERMISSION)
            }
        }
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
