package com.mindpill.app.clock

import com.mindpill.app.security.SecureFile
import android.app.AlarmManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.mindpill.app.R
import com.mindpill.app.domain.clock.HabitTimer
import com.mindpill.app.domain.clock.TimerCodec
import com.mindpill.app.domain.clock.TimerKind
import com.mindpill.app.domain.clock.StudyPresets
import com.mindpill.app.domain.clock.StudyEntry
import com.mindpill.app.domain.clock.StudyStats
import java.time.LocalDate
import com.mindpill.app.domain.clock.TimerBoard
import com.mindpill.app.domain.clock.TimerStatus
import com.mindpill.app.util.LiveUpdates
import com.mindpill.app.data.settings.IslandMode
import com.mindpill.app.service.DynamicIsland
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Concurrent habit timers. A running timer is just an end timestamp; the next completion is a
 * single AlarmManager wake-up, so nothing ticks in the background. [TimerService] keeps the
 * process alive (with a self-updating countdown notification) only while at least one runs.
 * All calls happen on the main thread.
 */
object TimerEngine {
    private val _timers = MutableStateFlow<List<HabitTimer>>(emptyList())
    val timers: StateFlow<List<HabitTimer>> = _timers.asStateFlow()
    private var nextId = 1L
    /** Sealed with the Keystore master key (an older plain timers.txt is read once and replaced). */
    private var store: SecureFile? = null

    private fun now() = System.currentTimeMillis()

    /** True once the saved timers are in memory (main thread). */
    private var restored = false

    /**
     * The timers saved before the app was closed or killed. Decrypting the file is slow-ish (it
     * may wake the Keystore), so Application.onCreate reads it on a background thread and hands
     * it to [applyRestored]; anything that touches the timers first calls [ensureRestored].
     */
    fun readSaved(context: Context): List<HabitTimer> =
        runCatching { SecureFile(context.applicationContext, FILE).readText()?.let(TimerCodec::decode) }.getOrNull().orEmpty()

    /** Installs the saved timers and re-arms the next wake-up (once; main thread). */
    fun applyRestored(context: Context, saved: List<HabitTimer>) {
        if (restored) return
        restored = true
        val app = context.applicationContext
        store = SecureFile(app, FILE)
        if (saved.isEmpty()) return
        _timers.value = saved
        nextId = saved.maxOf { it.id } + 1
        sync(app)
    }

    /**
     * Makes sure the saved timers are loaded before they're used or changed: a no-op normally,
     * a quick synchronous read when, say, a timer's wake-up starts the process before the
     * background read has landed (so a finished timer still chimes and nothing is overwritten).
     */
    fun ensureRestored(context: Context) {
        if (!restored) applyRestored(context, readSaved(context))
    }

    private fun persist() {
        val file = store ?: return
        val text = TimerCodec.encode(_timers.value)
        runCatching { if (text.isEmpty()) file.delete() else file.writeText(text) }
    }

    private const val FILE = "timers.txt"

    fun start(context: Context, label: String, emoji: String, durationMs: Long) =
        update(context) { it + HabitTimer(nextId++, label, emoji, durationMs).start(now()) }

    fun pause(context: Context, id: Long) = mutate(context, id) { it.pause(now()) }
    fun resume(context: Context, id: Long) = mutate(context, id) { if (it.isStudy) it else it.start(now()) }

    /** The running Study Mode session, if any. */
    fun studySession(): HabitTimer? =
        _timers.value.firstOrNull { it.isStudy && it.status == TimerStatus.RUNNING && it.endsAt > now() }

    /** End of the running Study Mode session (feeds locked, counting paused until then). */
    fun studyEndsAt(): Long? = TimerBoard.studyEndsAt(_timers.value, now())

    /**
     * Starts a Study Mode session: a countdown that locks Reels & Shorts until it ends. One at a
     * time; returns false if a session is already running.
     */
    fun startStudy(context: Context, label: String, emoji: String, minutes: Int): Boolean {
        ensureRestored(context)
        if (studySession() != null) return false
        val ms = minutes.coerceIn(StudyPresets.MIN_MINUTES, StudyPresets.MAX_MINUTES) * 60_000L
        update(context) { list -> list.filterNot { it.isStudy } + HabitTimer(nextId++, label, emoji, ms, kind = TimerKind.STUDY).start(now()) }
        return true
    }
    fun reset(context: Context, id: Long) = mutate(context, id) { if (it.isStudy) it else it.reset() }

    fun remove(context: Context, id: Long) {
        ensureRestored(context)
        // Ending a study session early still logs the minutes actually studied.
        _timers.value.firstOrNull { it.id == id && it.isStudy && it.status == TimerStatus.RUNNING }?.let { t ->
            StudyLog.add(context, ((t.durationMs - t.remaining(now())) / 60_000L).toInt())
        }
        NotificationManagerCompat.from(context).cancel(ClockNotifications.timerDoneId(id))
        update(context) { list -> list.filterNot { it.id == id } }
    }

    /** Called from the completion wake-up: finishes due timers, chimes, re-arms for the next. */
    fun onDue(context: Context) {
        ensureRestored(context)
        val (updated, finished) = TimerBoard.completeDue(_timers.value, now())
        _timers.value = updated
        finished.forEach { t ->
            if (t.isStudy) StudyLog.add(context, (t.durationMs / 60_000L).toInt())
            notifyDone(context, t)
        }
        sync(context)
    }

    private fun mutate(context: Context, id: Long, f: (HabitTimer) -> HabitTimer) =
        update(context) { list -> list.map { if (it.id == id) f(it) else it } }

    private fun update(context: Context, f: (List<HabitTimer>) -> List<HabitTimer>) {
        ensureRestored(context)
        _timers.value = f(_timers.value)
        sync(context)
    }

    private fun sync(context: Context) {
        persist()
        val app = context.applicationContext
        val am = app.getSystemService(AlarmManager::class.java)
        val due = dueIntent(app)
        val next = TimerBoard.nextDueAt(_timers.value)
        if (next == null) {
            am.cancel(due)
        } else {
            try {
                if (ClockPermissions.canScheduleExact(app)) {
                    am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, due)
                } else {
                    am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, due)
                }
            } catch (e: SecurityException) {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, due)
            }
        }
        if (TimerBoard.anyRunning(_timers.value)) TimerService.start(app)
    }

    private fun dueIntent(context: Context): PendingIntent = PendingIntent.getBroadcast(
        context, 7_100,
        Intent(context, AlarmReceiver::class.java).setAction(ClockActions.TIMER_DUE),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun notifyDone(context: Context, t: HabitTimer) {
        ClockNotifications.ensureChannels(context)
        if (ClockPermissions.notificationsOk(context)) {
            val n = NotificationCompat.Builder(context, ClockNotifications.CH_TIMER_DONE)
                .setSmallIcon(R.drawable.ic_stat_brain)
                .setContentTitle("${t.emoji} ${t.label} is done")
                .setContentText("${TimerBoard.format(t.durationMs)} complete. Nicely done.")
                .setCategory(NotificationCompat.CATEGORY_ALARM)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setContentIntent(ClockNotifications.openClockIntent(context, 7))
                .setAutoCancel(true)
                .build()
            runCatching { NotificationManagerCompat.from(context).notify(ClockNotifications.timerDoneId(t.id), n) }
        } else {
            // No notifications allowed: still chime once so the timer isn't silent.
            runCatching {
                RingtoneManager.getRingtone(context, RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION))?.apply {
                    audioAttributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build()
                    play()
                }
            }
        }
    }
}

/** Foreground service that exists only while a timer runs. No loops: the notification counts itself down. */
class TimerService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ClockNotifications.ensureChannels(this)
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
        val started = runCatching {
            ServiceCompat.startForeground(this, ClockNotifications.ID_TIMER, build(TimerEngine.timers.value), type)
        }.isSuccess
        if (!started) {
            stopSelf()
            return
        }
        scope.launch {
            combine(TimerEngine.timers, DynamicIsland.mode) { list, _ -> list }.collect { list ->
                if (!TimerBoard.anyRunning(list)) {
                    ServiceCompat.stopForeground(this@TimerService, ServiceCompat.STOP_FOREGROUND_REMOVE)
                    stopSelf()
                } else {
                    runCatching { NotificationManagerCompat.from(this@TimerService).notify(ClockNotifications.ID_TIMER, build(list)) }
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = START_NOT_STICKY

    private fun build(list: List<HabitTimer>): android.app.Notification {
        val running = list.filter { it.status == TimerStatus.RUNNING }.sortedBy { it.endsAt }
        val first = running.firstOrNull()
        return NotificationCompat.Builder(this, ClockNotifications.CH_TIMER)
            .setSmallIcon(R.drawable.ic_stat_brain)
            .setContentTitle(first?.let { "${it.emoji} ${it.label}" } ?: "Timer")
            .setContentText(if (running.size > 1) "and ${running.size - 1} more running" else "Running")
            .setOngoing(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_STOPWATCH)
            .setContentIntent(if (first?.isStudy == true) openStudyIntent() else ClockNotifications.openClockIntent(this, 8))
            .apply {
                if (first != null) {
                    setWhen(first.endsAt)
                    setShowWhen(true)
                    setUsesChronometer(true)
                    setChronometerCountDown(true)
                }
                // Native island mode: a Live Update, so the countdown rides in the status bar chip
                // on Android 16 (and OEM islands). Overlay/Off keep it a plain notification.
                if (DynamicIsland.mode.value == IslandMode.NATIVE) LiveUpdates.promote(this)
            }
            .build()
    }

    private fun openStudyIntent(): PendingIntent = PendingIntent.getActivity(
        this, 9,
        Intent(this, com.mindpill.app.MainActivity::class.java)
            .putExtra(com.mindpill.app.MainActivity.EXTRA_OPEN_STUDY, true)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        fun start(context: Context) {
            runCatching { ContextCompat.startForegroundService(context, Intent(context, TimerService::class.java)) }
        }
    }
}

/** Minutes studied per day (Study Mode sessions), kept on the device. Main thread only. */
object StudyLog {
    private const val LEGACY_PREFS = "study_log"
    private const val KEY = "entries"
    private const val FILE = "study_log.bin"
    private const val KEEP_DAYS = 120
    private val _entries = MutableStateFlow<List<StudyEntry>>(emptyList())
    val entries: StateFlow<List<StudyEntry>> = _entries.asStateFlow()

    private var restored = false

    /**
     * The saved log, decrypted (any thread; Application.onCreate reads it in the background).
     * The plain SharedPreferences copy older versions kept is moved into the sealed file once.
     */
    fun readSaved(context: Context): List<StudyEntry> {
        val app = context.applicationContext
        val file = SecureFile(app, FILE)
        val text = runCatching { file.readText() }.getOrNull() ?: run {
            val legacy = app.getSharedPreferences(LEGACY_PREFS, Context.MODE_PRIVATE)
            legacy.getString(KEY, null)?.also { old ->
                runCatching { file.writeText(old) }.onSuccess { legacy.edit().clear().commit(); app.deleteSharedPreferences(LEGACY_PREFS) }
            }
        }
        return StudyStats.decode(text.orEmpty())
    }

    /** Installs the saved log (once; main thread). */
    fun applyRestored(entries: List<StudyEntry>) {
        if (restored) return
        restored = true
        _entries.value = entries
    }

    /** Loads the log now if the background read hasn't landed yet (before any change is saved). */
    fun ensureRestored(context: Context) {
        if (!restored) applyRestored(readSaved(context))
    }

    /** Replaces whole days (from a cloud restore). */
    fun replaceDays(context: Context, days: Map<Long, List<Int>>) {
        if (days.isEmpty()) return
        ensureRestored(context)
        val next = _entries.value.filter { it.epochDay !in days.keys } + days.flatMap { (d, list) -> list.map { StudyEntry(d, it) } }
        _entries.value = next.sortedBy { it.epochDay }
        save(context)
    }

    fun add(context: Context, minutes: Int) {
        if (minutes <= 0) return
        ensureRestored(context)
        val today = LocalDate.now().toEpochDay()
        val next = (_entries.value + StudyEntry(today, minutes)).filter { it.epochDay > today - KEEP_DAYS }
        _entries.value = next
        save(context)
    }

    private fun save(context: Context) {
        runCatching { SecureFile(context.applicationContext, FILE).writeText(StudyStats.encode(_entries.value)) }
    }
}
