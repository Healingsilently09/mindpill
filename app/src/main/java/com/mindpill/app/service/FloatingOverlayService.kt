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
import android.os.Build
import android.os.IBinder
import android.util.TypedValue
import android.view.MotionEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.ImageView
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
import com.mindpill.app.domain.PillAlert
import com.mindpill.app.domain.Platform
import com.mindpill.app.domain.UsageStatus
import com.mindpill.app.util.Permissions
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import com.mindpill.app.util.dateChanges
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * Draggable floating Brain pill with a live count badge, shown while Reels/Shorts are on screen.
 * Runs as a foreground service with a silent, minimum-importance notification.
 */
class FloatingOverlayService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var glass: GlassPillWindow? = null
    private var brainView: ImageView? = null
    private var countView: TextView? = null
    private var shownSize: Int = -1
    private var shownMood: BrainMood? = null
    private var shownCount: Int = -1
    private var shownSurface: Platform? = null

    override fun onBind(intent: Intent?): IBinder? = null

    @OptIn(ExperimentalCoroutinesApi::class)
    override fun onCreate() {
        super.onCreate()
        if (runCatching { startAsForeground() }.isFailure) {
            // Android refused the foreground start (e.g. background-start limits); try again later.
            stopSelf()
            return
        }

        val container = appContainer

        // Idle cost is zero: nothing is observed until Reels/Shorts appear. While they are visible the
        // pill tracks settings and today's count; the date comes from system broadcasts, not polling.
        scope.launch {
            LiveState.activeSurface
                .flatMapLatest { surface ->
                    if (surface == null) {
                        flowOf(null)
                    } else {
                        // Only the platform on screen: IG count on Reels, YT count on Shorts. The live
                        // count rises the instant a reel counts (the encrypted write lands a moment
                        // later, batched) and never steps back, so the badge neither lags nor skips.
                        val count = dateChanges().flatMapLatest { day ->
                            LiveState.counts.observe(day.toEpochDay(), surface, container.usage.observeCount(day, surface))
                        }
                        combine(container.settings.settings, count) { s, c -> Triple(surface, s, c) }
                    }
                }
                // Settings re-emit for unrelated changes: redraw only when what's shown changes.
                .distinctUntilChanged()
                .collect { state ->
                    if (state == null) hidePill() else render(state.first, state.second, state.third)
                }
        }
        // Stop the service as soon as the pill is switched off, even while no feed is open.
        scope.launch {
            container.settings.settings.map { it.pillEnabled }.distinctUntilChanged().collect { if (!it) stopSelf() }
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
        if (glass == null || shownSize != s.pillSize.dp) {
            hidePill()
            showPill(s.pillSize.dp)
        }
        val limit = s.limitFor(surface)
        val mood = MoodCalculator.moodFor(count, limit)
        if (mood != shownMood) {
            brainView?.setImageResource(brainRes(mood))
            shownMood = mood
        }
        countView?.apply {
            text = "$count/$limit"
            contentDescription = "${surface.feedName}: $count of $limit today"
            setTextColor(ContextCompat.getColor(context, pillTextColor(MoodCalculator.pillAlert(count, limit))))
            if (surface == shownSurface && shownCount in 0 until count) pulse(this)
        }
        shownCount = count
        shownSurface = surface
    }

    /** Quick scale pulse on the counter when it goes up: hardware layer, no window re-layout. */
    private fun pulse(view: TextView) {
        view.animate().cancel()
        view.animate()
            .scaleX(1.28f).scaleY(1.28f)
            .setDuration(90)
            .setInterpolator(DecelerateInterpolator())
            .withLayer()
            .withEndAction {
                view.animate().scaleX(1f).scaleY(1f).setDuration(160).setInterpolator(OvershootInterpolator(2f)).withLayer().start()
            }
            .start()
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun showPill(sizeDp: Int) {
        val density = resources.displayMetrics.density
        val sizePx = (sizeDp * density).toInt()
        val pad = (sizePx * 0.10f).toInt().coerceAtLeast(2)
        val window = GlassPillWindow(this, R.layout.overlay_pill)
        val root = window.content
        root.setPadding(pad, pad, (pad * 2.4f).toInt(), pad)
        val brain = root.findViewById<ImageView>(R.id.pill_brain).apply {
            layoutParams = layoutParams.apply { width = sizePx; height = sizePx }
        }
        val text = root.findViewById<TextView>(R.id.pill_count).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_PX, sizePx * 0.44f)
            setPadding((pad * 1.2f).toInt(), 0, 0, 0)
        }
        root.setOnTouchListener(DragListener(window))
        // Default: tucked near the top-right edge, clear of Reels/Shorts controls.
        val firstTime = lastX == null
        val startX = lastX ?: (resources.displayMetrics.widthPixels - sizePx * 4)
        val startY = lastY ?: (TOP_OFFSET_DP * density).toInt()
        if (window.show(startX, startY)) {
            glass = window
            brainView = brain
            countView = text
            shownSize = sizeDp
            if (firstTime) {
                root.post { window.snapToEdge(animate = false) { x, y -> settled(window, x, y) } }
            } else {
                root.post { LiveState.pillBounds.value = window.bounds() }
            }
        }
    }

    private inner class DragListener(private val window: GlassPillWindow) : View.OnTouchListener {
        private var startX = 0
        private var startY = 0
        private var touchX = 0f
        private var touchY = 0f
        private var moved = false

        override fun onTouch(v: View, e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    window.cancelSnap()
                    startX = window.x; startY = window.y
                    touchX = e.rawX; touchY = e.rawY
                    moved = false
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - touchX
                    val dy = e.rawY - touchY
                    if (abs(dx) > TOUCH_SLOP || abs(dy) > TOUCH_SLOP) moved = true
                    if (moved) window.moveTo(startX + dx.toInt(), startY + dy.toInt())
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (moved) {
                    window.snapToEdge { x, y -> settled(window, x, y) }
                } else if (e.actionMasked == MotionEvent.ACTION_UP) {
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

    /** Remembers where the pill came to rest and tells the Dynamic Island to stay clear of it. */
    private fun settled(window: GlassPillWindow, x: Int, y: Int) {
        lastX = x
        lastY = y
        LiveState.pillBounds.value = window.bounds()
    }

    private fun hidePill() {
        LiveState.pillBounds.value = null
        glass?.dismissAnimated()
        glass = null
        brainView = null
        countView = null
        shownSize = -1
        shownMood = null
        shownCount = -1
    }

    override fun onDestroy() {
        glass?.dismiss()
        hidePill()
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL_ID = "mindpill_silent"
        private const val NOTIFICATION_ID = 42
        private const val ACTION_STOP = "com.mindpill.app.STOP_PILL"
        private const val TOUCH_SLOP = 12f
        private const val TOP_OFFSET_DP = 44
        private var lastX: Int? = null
        private var lastY: Int? = null

        fun brainRes(mood: BrainMood): Int = when (mood) {
            BrainMood.HAPPY -> R.drawable.brain_happy
            BrainMood.FOCUSED -> R.drawable.brain_focused
            BrainMood.WORRIED -> R.drawable.brain_worried
            BrainMood.DIZZY -> R.drawable.brain_dizzy
        }

        fun pillTextColor(alert: PillAlert): Int = when (alert) {
            PillAlert.NORMAL -> R.color.pill_text_normal
            PillAlert.CAUTION -> R.color.pill_text_caution
            PillAlert.OVER -> R.color.pill_text_over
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
