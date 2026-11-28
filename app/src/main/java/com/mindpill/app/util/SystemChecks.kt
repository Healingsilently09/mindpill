package com.mindpill.app.util

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.mindpill.app.clock.ClockPermissions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

/**
 * Permission and system-state checks (overlay, accessibility, usage access, device admin, alarms).
 * Each one is a binder call into a system service, so they never run on the UI thread or in the
 * first frame: they're read on a background thread every time the screen resumes, and the last
 * known answer is kept in memory so a screen opens already showing the right state.
 */
object SystemChecks {
    const val OVERLAY = "overlay"
    const val ACCESSIBILITY = "accessibility"
    const val USAGE = "usage"
    const val ADMIN = "admin"
    const val NOTIFICATIONS = "notifications"
    const val EXACT_ALARMS = "exactAlarms"
    const val FULL_SCREEN = "fullScreen"
    const val ALARM_NOTIFICATIONS = "alarmNotifications"

    private val readers: Map<String, (Context) -> Boolean> = mapOf(
        OVERLAY to Permissions::canDrawOverlays,
        ACCESSIBILITY to Permissions::isAccessibilityEnabled,
        USAGE to Permissions::hasUsageAccess,
        ADMIN to DeviceAdmin::isActive,
        NOTIFICATIONS to Permissions::hasNotificationPermission,
        EXACT_ALARMS to ClockPermissions::canScheduleExact,
        FULL_SCREEN to ClockPermissions::canUseFullScreen,
        ALARM_NOTIFICATIONS to ClockPermissions::notificationsOk,
    )

    private val lastKnown = ConcurrentHashMap<String, Boolean>()

    fun lastKnown(key: String): Boolean? = lastKnown[key]

    /** Reads one check (call off the main thread). */
    fun read(context: Context, key: String): Boolean {
        val value = runCatching { readers.getValue(key)(context) }.getOrDefault(false)
        lastKnown[key] = value
        return value
    }

    /** Warms every check in the background, e.g. at app start, so screens open with real values. */
    suspend fun prefetch(context: Context) = withContext(Dispatchers.IO) {
        readers.keys.forEach { read(context.applicationContext, it) }
    }
}

/**
 * The current value of a [SystemChecks] key, refreshed off the main thread on every resume. The
 * returned state can also be set directly (e.g. right after the user grants a permission).
 */
@Composable
fun rememberSystemCheck(key: String, default: Boolean): MutableState<Boolean> {
    val context = LocalContext.current.applicationContext
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val state = remember(key) { mutableStateOf(SystemChecks.lastKnown(key) ?: default) }
    LaunchedEffect(key, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            state.value = withContext(Dispatchers.IO) { SystemChecks.read(context, key) }
        }
    }
    return state
}
