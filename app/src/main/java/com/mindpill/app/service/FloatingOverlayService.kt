package com.mindpill.app.service

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.os.Build
import android.os.IBinder
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.mindpill.app.LiveState
import com.mindpill.app.MainActivity
import com.mindpill.app.R
import com.mindpill.app.appContainer
import com.mindpill.app.data.settings.AppSettings
import com.mindpill.app.domain.BrainMood
import com.mindpill.app.domain.MoodCalculator
import com.mindpill.app.domain.Platform
import com.mindpill.app.domain.UsageStatus
import com.mindpill.app.util.Permissions
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import java.time.LocalDate
import kotlin.math.abs

/**
 * Draggable floating Brain pill with a live count badge, shown while Reels/Shorts are on screen.
 * Runs as a foreground service with a silent, minimum-importance notification.
 */
class FloatingOverlayService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var windowManager: WindowManager
    private var pill: LinearLayout? = null
    private var brainView: ImageView? = null
    private var countView: TextView? = null
    private var params: WindowManager.LayoutParams? = null
    private var shownSize: Int = -1

    override fun onBind(intent: Intent?): IBinder? = null

    @OptIn(ExperimentalCoroutinesApi::class)
    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(WindowManager::class.java)
        if (runCatching { startAsForeground() }.isFailure) {
            // Android refused the foreground start (e.g. background-start limits); try again later.
            stopSelf()
            return
        }

        val container = appContainer
        val today = flow {
            while (true) {
                emit(LocalDate.now())
                delay(60_000)
            }
        }.distinctUntilChanged()
        val count = today.flatMapLatest { container.usage.observeCount(it) }

        scope.launch {
            combine(LiveState.activeSurface, container.settings.settings, count) { surface, s, c -> Triple(surface, s, c) }
                .collect { (surface, s, c) -> render(surface, s, c) }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    private fun startAsForeground() {
        val nm = getSystemService(NotificationManager::class.java)
        val channel = NotificationChannel(CHANNEL_ID, getString(R.string.notification_channel_name), NotificationManager.IMPORTANCE_MIN).apply {
            description = getString(R.string.notification_channel_description)
            setShowBadge(false)
            setSound(null, null)
            enableVibration(false)
        }
        nm.createNotificationChannel(channel)
        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_brain)
            .setContentTitle(getString(R.string.notification_title))
            .setContentText(getString(R.string.notification_text))
            .setContentIntent(openAppIntent())
            .setOngoing(true)
            .setSilent(true)
            .setShowWhen(false)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_DEFERRED)
            .build()
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        } else {
            0
        }
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, type)
    }

    private fun openAppIntent(): PendingIntent = PendingIntent.getActivity(
        this, 0,
        Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun render(surface: Platform?, s: AppSettings, count: Int) {
        if (!s.pillEnabled) {
            stopSelf()
            return
        }
        if (surface == null || !Permissions.canDrawOverlays(this)) {
            hidePill()
            return
        }
        if (pill == null || shownSize != s.pillSize.dp) {
            hidePill()
            showPill(s.pillSize.dp)
        }
        val mood = MoodCalculator.moodFor(count, s.dailyLimit)
        brainView?.setImageResource(brainRes(mood))
        countView?.apply {
            text = "$count/${s.dailyLimit}"
            setTextColor(ContextCompat.getColor(context, statusColor(MoodCalculator.statusFor(mood))))
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun showPill(sizeDp: Int) {
        val density = resources.displayMetrics.density
        val sizePx = (sizeDp * density).toInt()
        val pad = (sizePx * 0.14f).toInt()
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = ContextCompat.getDrawable(context, R.drawable.pill_bg)
            setPadding(pad, pad / 2, pad * 2, pad / 2)
            contentDescription = "MindPill counter. Tap to open MindPill."
        }
        val brain = ImageView(this).apply { setImageResource(R.drawable.brain_happy) }
        layout.addView(brain, LinearLayout.LayoutParams(sizePx, sizePx))
        val text = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_PX, sizePx * 0.36f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(pad, 0, 0, 0)
        }
        layout.addView(text)

        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = lastX ?: (resources.displayMetrics.widthPixels - sizePx * 3)
            y = lastY ?: (resources.displayMetrics.heightPixels / 4)
        }
        layout.setOnTouchListener(DragListener(lp))
        runCatching { windowManager.addView(layout, lp) }.onSuccess {
            pill = layout
            brainView = brain
            countView = text
            params = lp
            shownSize = sizeDp
        }
    }

    private inner class DragListener(private val lp: WindowManager.LayoutParams) : View.OnTouchListener {
        private var startX = 0
        private var startY = 0
        private var touchX = 0f
        private var touchY = 0f
        private var moved = false

        override fun onTouch(v: View, e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startX = lp.x; startY = lp.y
                    touchX = e.rawX; touchY = e.rawY
                    moved = false
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - touchX
                    val dy = e.rawY - touchY
                    if (abs(dx) > TOUCH_SLOP || abs(dy) > TOUCH_SLOP) moved = true
                    if (moved) {
                        lp.x = startX + dx.toInt()
                        lp.y = startY + dy.toInt()
                        lastX = lp.x; lastY = lp.y
                        runCatching { windowManager.updateViewLayout(v, lp) }
                    }
                }
                MotionEvent.ACTION_UP -> if (!moved) {
                    v.performClick()
                    startActivity(
                        Intent(this@FloatingOverlayService, MainActivity::class.java)
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
                    )
                }
            }
            return true
        }
    }

    private fun hidePill() {
        pill?.let { runCatching { windowManager.removeView(it) } }
        pill = null
        brainView = null
        countView = null
        params = null
        shownSize = -1
    }

    override fun onDestroy() {
        hidePill()
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL_ID = "mindpill_silent"
        private const val NOTIFICATION_ID = 42
        private const val ACTION_STOP = "com.mindpill.app.STOP_PILL"
        private const val TOUCH_SLOP = 12f
        private var lastX: Int? = null
        private var lastY: Int? = null

        fun brainRes(mood: BrainMood): Int = when (mood) {
            BrainMood.HAPPY -> R.drawable.brain_happy
            BrainMood.FOCUSED -> R.drawable.brain_focused
            BrainMood.WORRIED -> R.drawable.brain_worried
            BrainMood.DIZZY -> R.drawable.brain_dizzy
        }

        fun statusColor(status: UsageStatus): Int = when (status) {
            UsageStatus.GOOD -> R.color.status_good
            UsageStatus.CAUTION -> R.color.status_caution
            UsageStatus.OVER -> R.color.status_over
        }

        /** Starts the pill service if overlays are allowed. Background-start limits are tolerated. */
        fun start(context: Context) {
            if (!Permissions.canDrawOverlays(context)) return
            runCatching {
                ContextCompat.startForegroundService(context, Intent(context, FloatingOverlayService::class.java))
            }
        }

        fun stop(context: Context) {
            runCatching { context.stopService(Intent(context, FloatingOverlayService::class.java)) }
        }
    }
}
