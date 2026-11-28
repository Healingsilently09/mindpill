package com.mindpill.app.clock

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import com.mindpill.app.MindPillApp
import com.mindpill.app.R
import com.mindpill.app.appContainer
import com.mindpill.app.data.Alarm
import com.mindpill.app.domain.clock.AlarmGesture
import com.mindpill.app.domain.clock.DismissChallenge
import com.mindpill.app.domain.clock.MotionGesture
import com.mindpill.app.domain.clock.MotionGestureDetector
import com.mindpill.app.domain.clock.VolumeRamp
import com.mindpill.app.util.Permissions
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.format.DateTimeFormatter

/**
 * Rings one alarm: sound (alarm stream, optional gradual volume), vibration, wake lock and the
 * full-screen ring UI. Lives only while ringing; every resource (player, vibrator, sensor listener,
 * wake lock, timers) is released in [stopRinging].
 */
class AlarmRingService : Service(), SensorEventListener {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val handler = Handler(Looper.getMainLooper())
    private var alarm: Alarm? = null
    private var player: MediaPlayer? = null
    private var vibrator: Vibrator? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var sensorManager: SensorManager? = null
    private var focusRequest: AudioFocusRequest? = null
    private val detector = MotionGestureDetector()
    private var ringStartedAt = 0L

    private val alarmAttributes: AudioAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ALARM)
        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
        .build()

    private val autoSilence = Runnable { finishRinging(missed = true) }

    private val rampStep = object : Runnable {
        override fun run() {
            val p = player ?: return
            val elapsed = SystemClock.elapsedRealtime() - ringStartedAt
            val v = VolumeRamp.volumeAt(elapsed, RAMP_MS)
            runCatching { p.setVolume(v, v) }
            if (elapsed < RAMP_MS) handler.postDelayed(this, RAMP_STEP_MS) // bounded: stops once at full volume
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        ClockNotifications.ensureChannels(this)
        when (intent?.action) {
            ClockActions.RING -> {
                goForeground(baseNotification("Alarm", null, null).build())
                val id = intent.getLongExtra(ClockActions.EXTRA_ID, -1)
                scope.launch {
                    val next = withContext(Dispatchers.IO) { appContainer.alarms.get(id) }
                    when {
                        next == null || !next.enabled -> if (alarm == null) stopRinging()
                        else -> {
                            if (alarm != null) finishRinging(missed = true, stopService = false)
                            ring(next)
                        }
                    }
                }
            }
            ClockActions.SNOOZE -> snooze()
            ClockActions.DISMISS -> finishRinging(missed = false)
            else -> if (alarm == null) stopRinging()
        }
        return START_NOT_STICKY
    }

    private fun ring(a: Alarm) {
        alarm = a
        ringStartedAt = SystemClock.elapsedRealtime()
        AlarmRingState.ringing.value = RingingAlarm(a, a.snooze.canSnooze(a.snoozeCount), a.snooze.remaining(a.snoozeCount))

        val pm = getSystemService(PowerManager::class.java)
        wakeLock = pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "MindPill:alarm")?.apply {
            acquire((a.ringMinutes.coerceAtLeast(1) + 1) * 60_000L)
        }
        notifyRing(a)
        // Direct launch works when MindPill may start activities (e.g. the overlay permission is on);
        // otherwise the full-screen notification brings the ring screen up.
        runCatching {
            startActivity(
                Intent(this, AlarmRingActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_USER_ACTION),
            )
        }
        startSound(a)
        if (a.vibrate) startVibration()
        if (a.gesture != AlarmGesture.NONE) startGestures()
        if (a.ringMinutes > 0) handler.postDelayed(autoSilence, a.ringMinutes * 60_000L)
    }

    // ---- Sound & vibration ----------------------------------------------------------------

    private fun startSound(a: Alarm) {
        val audio = getSystemService(AudioManager::class.java)
        focusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            .setAudioAttributes(alarmAttributes)
            .build()
            .also { audio?.requestAudioFocus(it) }
        val candidates = listOfNotNull(
            a.ringtoneUri?.let(Uri::parse),
            RingtoneManager.getActualDefaultRingtoneUri(this, RingtoneManager.TYPE_ALARM),
            RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM),
            RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE),
        )
        for (uri in candidates) {
            val mp = MediaPlayer()
            val ok = runCatching {
                mp.setAudioAttributes(alarmAttributes)
                mp.setDataSource(this, uri)
                mp.isLooping = true
                val start = if (a.gradualVolume) VolumeRamp.START else 1f
                mp.setVolume(start, start)
                mp.setOnPreparedListener {
                    it.start()
                    if (a.gradualVolume) handler.post(rampStep)
                }
                mp.prepareAsync()
            }.isSuccess
            if (ok) {
                player = mp
                return
            }
            mp.release()
        }
    }

    private fun startVibration() {
        val v = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            getSystemService(VibratorManager::class.java)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            getSystemService(Vibrator::class.java)
        } ?: return
        vibrator = v
        @Suppress("DEPRECATION")
        v.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 700, 500), 0), alarmAttributes)
    }

    // ---- Gestures (sensor registered only while ringing) -------------------------------------

    private fun startGestures() {
        val sm = getSystemService(SensorManager::class.java) ?: return
        val accel = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) ?: return
        detector.reset()
        sensorManager = sm
        sm.registerListener(this, accel, SensorManager.SENSOR_DELAY_UI)
    }

    override fun onSensorChanged(event: SensorEvent) {
        val a = alarm ?: return
        val gesture = detector.onSample(event.values[0], event.values[1], event.values[2], event.timestamp / 1_000_000) ?: return
        val matches = when (gesture) {
            MotionGesture.FLIP -> a.gesture == AlarmGesture.FLIP_SNOOZE || a.gesture == AlarmGesture.FLIP_DISMISS
            MotionGesture.SHAKE -> a.gesture == AlarmGesture.SHAKE_SNOOZE || a.gesture == AlarmGesture.SHAKE_DISMISS
        }
        if (!matches) return
        if (a.gesture.snoozes) snooze() else finishRinging(missed = false)
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    // ---- Snooze / dismiss ------------------------------------------------------------------

    private fun snooze() {
        val a = alarm ?: return stopRinging()
        if (!a.snooze.canSnooze(a.snoozeCount)) return
        val updated = a.copy(snoozeCount = a.snoozeCount + 1, snoozedUntil = a.snooze.snoozeUntil(System.currentTimeMillis()))
        persist(updated)
        stopRinging()
    }

    /** Dismissed by the user, or auto-silenced ([missed]) after the ring duration. */
    private fun finishRinging(missed: Boolean, stopService: Boolean = true) {
        val a = alarm ?: return if (stopService) stopRinging() else Unit
        persist(a.afterRinging())
        if (missed) notifyMissed(a)
        if (stopService) stopRinging() else releaseRinging()
    }

    /** Saves and reschedules on the app scope so stopping the service can't cut the write short. */
    private fun persist(updated: Alarm) {
        val app = applicationContext as MindPillApp
        app.appScope.launch {
            app.container.alarms.save(updated)
            app.container.alarmScheduler.schedule(updated)
        }
    }

    private fun releaseRinging() {
        handler.removeCallbacksAndMessages(null)
        player?.let { runCatching { it.stop() }; it.release() }
        player = null
        focusRequest?.let { getSystemService(AudioManager::class.java)?.abandonAudioFocusRequest(it) }
        focusRequest = null
        vibrator?.cancel()
        vibrator = null
        sensorManager?.unregisterListener(this)
        sensorManager = null
        wakeLock?.takeIf { it.isHeld }?.release()
        wakeLock = null
        alarm = null
        AlarmRingState.ringing.value = null
    }

    private fun stopRinging() {
        releaseRinging()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        if (alarm != null) releaseRinging()
        scope.cancel()
        super.onDestroy()
    }

    // ---- Notifications ---------------------------------------------------------------------

    private fun goForeground(notification: Notification) {
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK else 0
        ServiceCompat.startForeground(this, ClockNotifications.ID_RING, notification, type)
    }

    private fun ringScreenIntent(): PendingIntent = PendingIntent.getActivity(
        this, 3,
        Intent(this, AlarmRingActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_USER_ACTION),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun serviceAction(action: String, code: Int): PendingIntent = PendingIntent.getService(
        this, code, Intent(this, AlarmRingService::class.java).setAction(action),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun baseNotification(title: String, text: String?, a: Alarm?): NotificationCompat.Builder {
        val screen = ringScreenIntent()
        return NotificationCompat.Builder(this, ClockNotifications.CH_ALARM)
            .setSmallIcon(R.drawable.ic_stat_brain)
            .setContentTitle(title)
            .setContentText(text)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setSilent(true)
            .setFullScreenIntent(screen, true)
            .setContentIntent(screen)
            .apply {
                if (a != null && a.snooze.canSnooze(a.snoozeCount)) {
                    addAction(0, "Snooze ${a.snoozeMinutes} min", serviceAction(ClockActions.SNOOZE, 4))
                }
                // Only the plain slide challenge may be skipped from the notification.
                if (a != null && a.challenge == DismissChallenge.SLIDE) {
                    addAction(0, "Dismiss", serviceAction(ClockActions.DISMISS, 5))
                }
            }
    }

    private fun notifyRing(a: Alarm) {
        val time = java.time.LocalTime.of(a.hour, a.minute).format(TIME)
        val n = baseNotification(a.displayLabel, "Ringing · $time", a).build()
        if (Permissions.hasNotificationPermission(this)) {
            runCatching { NotificationManagerCompat.from(this).notify(ClockNotifications.ID_RING, n) }
        }
    }

    private fun notifyMissed(a: Alarm) {
        if (!ClockPermissions.notificationsOk(this)) return
        val time = java.time.LocalTime.of(a.hour, a.minute).format(TIME)
        val n = NotificationCompat.Builder(this, ClockNotifications.CH_REMINDER)
            .setSmallIcon(R.drawable.ic_stat_brain)
            .setContentTitle("Missed alarm · $time")
            .setContentText("${a.displayLabel} rang for ${a.ringMinutes} min and was silenced.")
            .setContentIntent(ClockNotifications.openClockIntent(this, 6))
            .setAutoCancel(true)
            .build()
        runCatching { NotificationManagerCompat.from(this).notify(ClockNotifications.missedId(a.id), n) }
    }

    companion object {
        private const val RAMP_MS = 30_000L
        private const val RAMP_STEP_MS = 500L
        private val TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("h:mm a")

        fun command(context: Context, action: String) {
            context.startService(Intent(context, AlarmRingService::class.java).setAction(action))
        }
    }
}
