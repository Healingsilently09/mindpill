package com.mindpill.app.clock

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationManagerCompat
import com.mindpill.app.MainActivity
import com.mindpill.app.data.Alarm
import com.mindpill.app.domain.clock.AlarmMath
import com.mindpill.app.util.Permissions
import kotlinx.coroutines.flow.MutableStateFlow
import java.time.ZonedDateTime

object ClockActions {
    const val RING = "com.mindpill.app.clock.RING"
    const val REMINDER = "com.mindpill.app.clock.REMINDER"
    const val SKIP = "com.mindpill.app.clock.SKIP"
    const val SNOOZE = "com.mindpill.app.clock.SNOOZE"
    const val DISMISS = "com.mindpill.app.clock.DISMISS"
    const val TIMER_DUE = "com.mindpill.app.clock.TIMER_DUE"
    const val EXTRA_ID = "alarm_id"
    const val EXTRA_RING_AT = "ring_at"
    const val EXTRA_OPEN_CLOCK = "open_clock"
}

object ClockNotifications {
    const val CH_ALARM = "clock_alarm"
    const val CH_REMINDER = "clock_reminder"
    const val CH_TIMER = "clock_timer"
    const val CH_TIMER_DONE = "clock_timer_done"
    const val ID_RING = 7_001
    const val ID_TIMER = 7_002
    fun reminderId(alarmId: Long) = 8_000 + (alarmId % 1_000).toInt()
    fun missedId(alarmId: Long) = 9_000 + (alarmId % 1_000).toInt()
    fun timerDoneId(timerId: Long) = 10_000 + (timerId % 1_000).toInt()

    fun ensureChannels(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannels(
            listOf(
                NotificationChannel(CH_ALARM, "Alarms", NotificationManager.IMPORTANCE_HIGH).apply {
                    description = "Ringing alarms (MindPill plays the sound itself)."
                    setSound(null, null)
                    enableVibration(false)
                    lockscreenVisibility = android.app.Notification.VISIBILITY_PUBLIC
                    setBypassDnd(true)
                },
                NotificationChannel(CH_REMINDER, "Alarm reminders", NotificationManager.IMPORTANCE_DEFAULT).apply {
                    description = "Optional heads-up 15 minutes before an alarm."
                },
                NotificationChannel(CH_TIMER, "Running timers", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "Silent countdown while habit timers run."
                    setSound(null, null)
                    setShowBadge(false)
                },
                NotificationChannel(CH_TIMER_DONE, "Timer finished", NotificationManager.IMPORTANCE_HIGH).apply {
                    description = "Chime when a habit timer completes."
                    enableVibration(true)
                },
            ),
        )
    }

    fun openClockIntent(context: Context, requestCode: Int = 0): PendingIntent = PendingIntent.getActivity(
        context, requestCode,
        Intent(context, MainActivity::class.java)
            .putExtra(ClockActions.EXTRA_OPEN_CLOCK, true)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
}

/** What the full-screen ring UI shows. Set only while an alarm is actually ringing. */
data class RingingAlarm(val alarm: Alarm, val canSnooze: Boolean, val snoozesLeft: Int)

object AlarmRingState {
    val ringing = MutableStateFlow<RingingAlarm?>(null)
}

/** Exact-alarm, full-screen and notification permission checks plus the screens that grant them. */
object ClockPermissions {
    fun canScheduleExact(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            context.getSystemService(AlarmManager::class.java)?.canScheduleExactAlarms() == true

    fun exactAlarmSettings(context: Context): Intent =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:${context.packageName}"))
        } else {
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))
        }.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun canUseFullScreen(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE ||
            context.getSystemService(NotificationManager::class.java)?.canUseFullScreenIntent() == true

    fun fullScreenSettings(context: Context): Intent =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, Uri.parse("package:${context.packageName}"))
        } else {
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))
        }.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun notificationsOk(context: Context): Boolean =
        Permissions.hasNotificationPermission(context) && NotificationManagerCompat.from(context).areNotificationsEnabled()
}

/**
 * Schedules alarms with AlarmManager. setAlarmClock() is used when exact alarms are allowed: it
 * wakes the device from Doze at the exact minute and shows the alarm icon. Without the permission
 * it falls back to an inexact while-idle alarm, which the Clock tab warns about.
 */
class AlarmScheduler(private val context: Context) {
    private val alarmManager = context.getSystemService(AlarmManager::class.java)

    fun schedule(alarm: Alarm, now: ZonedDateTime = ZonedDateTime.now()) {
        cancel(alarm.id)
        val ring = AlarmMath.nextRing(alarm.rule, now) ?: return
        val ringMs = ring.toInstant().toEpochMilli()
        val operation = ringIntent(alarm.id)
        val exact = ClockPermissions.canScheduleExact(context)
        try {
            if (exact) {
                alarmManager.setAlarmClock(AlarmManager.AlarmClockInfo(ringMs, ClockNotifications.openClockIntent(context, 1)), operation)
            } else {
                alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, ringMs, operation)
            }
        } catch (e: SecurityException) {
            alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, ringMs, operation)
        }
        if (alarm.reminder && alarm.snoozedUntil == null) {
            AlarmMath.reminderAt(ring, now)?.let { at ->
                val reminder = reminderIntent(alarm.id, ringMs)
                val atMs = at.toInstant().toEpochMilli()
                try {
                    if (exact) {
                        alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMs, reminder)
                    } else {
                        alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMs, reminder)
                    }
                } catch (e: SecurityException) {
                    alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMs, reminder)
                }
            }
        }
    }

    fun cancel(alarmId: Long) {
        alarmManager.cancel(ringIntent(alarmId))
        alarmManager.cancel(reminderIntent(alarmId, 0))
        NotificationManagerCompat.from(context).cancel(ClockNotifications.reminderId(alarmId))
    }

    fun scheduleAll(alarms: List<Alarm>) = alarms.forEach { schedule(it) }

    private fun ringIntent(alarmId: Long): PendingIntent = PendingIntent.getBroadcast(
        context, (alarmId * 2).toInt(),
        Intent(context, AlarmReceiver::class.java).setAction(ClockActions.RING).putExtra(ClockActions.EXTRA_ID, alarmId),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun reminderIntent(alarmId: Long, ringAt: Long): PendingIntent = PendingIntent.getBroadcast(
        context, (alarmId * 2 + 1).toInt(),
        Intent(context, AlarmReceiver::class.java).setAction(ClockActions.REMINDER)
            .putExtra(ClockActions.EXTRA_ID, alarmId).putExtra(ClockActions.EXTRA_RING_AT, ringAt),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
}
