package com.mindpill.app.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.mindpill.app.appContainer
import com.mindpill.app.widget.MindPillWidgetProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * After reboot or app update: restores the floating pill and widget, and reschedules every alarm
 * (AlarmManager forgets them on reboot). Clock or time-zone changes and exact-alarm permission
 * changes also reschedule, so alarms always ring at the right wall-clock time.
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action !in HANDLED) return
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val c = context.appContainer
                c.alarmScheduler.scheduleAll(c.alarms.all())
                if (action != Intent.ACTION_BOOT_COMPLETED && action != Intent.ACTION_MY_PACKAGE_REPLACED) return@launch
                if (c.settings.current().pillEnabled) FloatingOverlayService.start(context)
                MindPillWidgetProvider.requestUpdate(context)
            } finally {
                pending.finish()
            }
        }
    }

    private companion object {
        val HANDLED = setOf(
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED,
            "android.app.action.SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED",
        )
    }
}
