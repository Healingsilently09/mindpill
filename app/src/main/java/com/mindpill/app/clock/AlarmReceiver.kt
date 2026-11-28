package com.mindpill.app.clock

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.mindpill.app.R
import com.mindpill.app.appContainer
import com.mindpill.app.domain.clock.AlarmMath
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** Receives AlarmManager wake-ups for alarms, reminders and timer completions. */
class AlarmReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getLongExtra(ClockActions.EXTRA_ID, -1)
        when (intent.action) {
            ClockActions.RING -> ContextCompat.startForegroundService(
                context,
                Intent(context, AlarmRingService::class.java).setAction(ClockActions.RING).putExtra(ClockActions.EXTRA_ID, id),
            )
            ClockActions.REMINDER -> async { showReminder(context, id, intent.getLongExtra(ClockActions.EXTRA_RING_AT, 0)) }
            ClockActions.SKIP -> async { skip(context, id, intent.getLongExtra(ClockActions.EXTRA_RING_AT, 0)) }
            ClockActions.TIMER_DUE -> TimerEngine.onDue(context)
        }
    }

    private fun async(block: suspend () -> Unit) {
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                block()
            } finally {
                pending.finish()
            }
        }
    }

    private suspend fun showReminder(context: Context, id: Long, ringAt: Long) {
        val alarm = context.appContainer.alarms.get(id) ?: return
        if (!alarm.enabled) return
        ClockNotifications.ensureChannels(context)
        val time = Instant.ofEpochMilli(ringAt).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("h:mm a"))
        val skip = PendingIntent.getBroadcast(
            context, (id * 2 + 1).toInt() + 50_000,
            Intent(context, AlarmReceiver::class.java).setAction(ClockActions.SKIP)
                .putExtra(ClockActions.EXTRA_ID, id).putExtra(ClockActions.EXTRA_RING_AT, ringAt),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val notification = NotificationCompat.Builder(context, ClockNotifications.CH_REMINDER)
            .setSmallIcon(R.drawable.ic_stat_brain)
            .setContentTitle("${alarm.displayLabel} at $time")
            .setContentText("Your alarm rings in 15 minutes.")
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setContentIntent(ClockNotifications.openClockIntent(context, 2))
            .addAction(0, if (alarm.repeats) "Skip this one" else "Turn off", skip)
            .setAutoCancel(true)
            .build()
        if (ClockPermissions.notificationsOk(context)) {
            runCatching { NotificationManagerCompat.from(context).notify(ClockNotifications.reminderId(id), notification) }
        }
    }

    /** Skips the upcoming occurrence (repeating) or turns a one-off alarm off. */
    private suspend fun skip(context: Context, id: Long, ringAt: Long) {
        val c = context.appContainer
        val alarm = c.alarms.get(id) ?: return
        val ring = Instant.ofEpochMilli(ringAt).atZone(ZoneId.systemDefault())
        val updated = if (alarm.repeats) alarm.copy(skipUntil = AlarmMath.skipUntilAfter(ring)) else alarm.copy(enabled = false)
        c.alarms.save(updated)
        c.alarmScheduler.schedule(updated)
        NotificationManagerCompat.from(context).cancel(ClockNotifications.reminderId(id))
    }
}
