package com.mindpill.app.service

import android.accessibilityservice.AccessibilityService
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.core.content.ContextCompat
import com.mindpill.app.AppContainer
import com.mindpill.app.LiveState
import com.mindpill.app.appContainer
import com.mindpill.app.data.settings.AppSettings
import com.mindpill.app.domain.BlockEngine
import com.mindpill.app.domain.LongVideoDetector
import com.mindpill.app.domain.LongVideoPolicy
import com.mindpill.app.domain.WatchKind
import com.mindpill.app.domain.Platform
import com.mindpill.app.domain.Schedule
import com.mindpill.app.domain.ShieldMatcher
import com.mindpill.app.domain.SwipeCounter
import com.mindpill.app.domain.WatchSegment
import com.mindpill.app.domain.WatchTimeTracker
import com.mindpill.app.widget.MindPillWidgetProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.ZonedDateTime
import java.util.ArrayDeque

/**
 * Counts Reels/Shorts swipes and watch time, enforces Block locks, and runs the 18+ Shield
 * over browser address bars, titles and in-app web views. All processing is on-device.
 */
class MindPillAccessibilityService : AccessibilityService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var container: AppContainer
    private lateinit var overlay: BlockOverlayController

    @Volatile private var settings = AppSettings()
    @Volatile private var schedules: List<Schedule> = emptyList()
    private var shield: ShieldMatcher = ShieldMatcher.withBuiltIns()

    private val swipeCounter = SwipeCounter()
    private val watchTracker = WatchTimeTracker()
    private val longTracker = WatchTimeTracker(kind = WatchKind.LONG_FORM)
    private var longVideo = false
    private var longQuietUntil = 0L
    private var surface: Platform? = null
    private var pendingSurfaceCheck: Platform? = null
    private var lastSurfaceCheckAt = 0L
    private val lastShieldScanAt = HashMap<String, Long>()
    private var shieldQuietUntil = 0L
    private var blockQuietUntil = 0L
    private var lastDay: LocalDate = LocalDate.now()
    private var tickerJob: Job? = null

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == Intent.ACTION_SCREEN_OFF) {
                setSurface(null)
                setLongVideo(false)
            }
        }
    }

    private val surfaceCheck = Runnable {
        val p = pendingSurfaceCheck ?: return@Runnable
        pendingSurfaceCheck = null
        lastSurfaceCheckAt = SystemClock.uptimeMillis()
        val shorts = isReelSurfaceVisible(p)
        setSurface(if (shorts) p else null)
        // A YouTube screen is either Shorts (quick browse) or a regular video (deep dive), never both.
        setLongVideo(p == Platform.YOUTUBE && !shorts && isLongVideoVisible())
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        container = appContainer
        overlay = BlockOverlayController(this)
        LiveState.accessibilityConnected.value = true

        scope.launch {
            container.settings.settings.collect { s ->
                val shieldChanged = s.shieldKeywords != settings.shieldKeywords || s.shieldDomains != settings.shieldDomains
                settings = s
                if (shieldChanged) {
                    shield = withContext(Dispatchers.Default) { ShieldMatcher.withBuiltIns(s.shieldKeywords, s.shieldDomains) }
                }
                if (s.pillEnabled) FloatingOverlayService.start(this@MindPillAccessibilityService)
            }
        }
        scope.launch { container.schedules.schedules.collect { schedules = it } }
        tickerJob = scope.launch {
            while (isActive) {
                delay(TICK_MS)
                onTick()
            }
        }
        ContextCompat.registerReceiver(this, screenReceiver, IntentFilter(Intent.ACTION_SCREEN_OFF), ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        event ?: return
        val pkg = event.packageName?.toString() ?: return
        if (pkg == packageName) return

        val platform = Platform.fromPackage(pkg)
        if (platform != null) {
            handleSocialEvent(event, platform)
        } else if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED && !isTransientPackage(pkg)) {
            setSurface(null)
            setLongVideo(false)
        }
        if (settings.shieldEnabled) handleShield(event, pkg)
    }

    // ---- Reels / Shorts ---------------------------------------------------------------------

    private fun handleSocialEvent(event: AccessibilityEvent, platform: Platform) {
        when (event.eventType) {
            AccessibilityEvent.TYPE_VIEW_SCROLLED -> {
                val viewId = event.source?.viewIdResourceName
                val className = event.className?.toString().orEmpty()
                val fromPager = SurfaceIds.isReelPager(platform, viewId) ||
                    (surface == platform && (className.contains("ViewPager") || className.contains("RecyclerView")))
                if (!fromPager) {
                    requestSurfaceCheck(platform)
                    return
                }
                if (surface != platform) setSurface(platform)
                val now = System.currentTimeMillis()
                if (swipeCounter.onScroll(platform, event.fromIndex, event.toIndex, now)) onReelCounted(platform, now)
            }
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED,
            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED -> requestSurfaceCheck(platform)
        }
    }

    private fun requestSurfaceCheck(platform: Platform) {
        pendingSurfaceCheck = platform
        handler.removeCallbacks(surfaceCheck)
        val since = SystemClock.uptimeMillis() - lastSurfaceCheckAt
        handler.postDelayed(surfaceCheck, if (since >= SURFACE_CHECK_MS) 0 else SURFACE_CHECK_MS - since)
    }

    private fun isReelSurfaceVisible(platform: Platform): Boolean {
        val root = rootInActiveWindow ?: return false
        if (root.packageName?.toString() != platform.packageName) return false
        return SurfaceIds.containerIds(platform).any { id ->
            root.findAccessibilityNodeInfosByViewId(id).orEmpty().any { it.isVisibleToUser }
        }
    }

    private fun setSurface(platform: Platform?) {
        if (platform == surface) return
        surface = platform
        swipeCounter.reset()
        watchTracker.update(platform, System.currentTimeMillis())?.let(::saveWatch)
        LiveState.activeSurface.value = platform
        if (platform != null) {
            if (settings.pillEnabled) FloatingOverlayService.start(this)
            enforceBlocks(platform)
        }
    }

    // ---- YouTube long-form videos ----------------------------------------------------------

    /** True when YouTube's regular player is on screen and expanded (watch page or fullscreen). */
    private fun isLongVideoVisible(): Boolean {
        val root = rootInActiveWindow ?: return false
        if (root.packageName?.toString() != Platform.YOUTUBE.packageName) return false
        val screenWidth = resources.displayMetrics.widthPixels
        val bounds = Rect()
        return SurfaceIds.longVideoPlayerIds().any { id ->
            root.findAccessibilityNodeInfosByViewId(id).orEmpty().any { node ->
                node.isVisibleToUser && run {
                    node.getBoundsInScreen(bounds)
                    LongVideoDetector.isExpandedPlayer(bounds.width(), screenWidth)
                }
            }
        }
    }

    private fun setLongVideo(active: Boolean) {
        if (active == longVideo) return
        longVideo = active
        longTracker.update(if (active) Platform.YOUTUBE else null, System.currentTimeMillis())?.let(::saveWatch)
        if (active) enforceLongVideoLimit()
    }

    private fun enforceLongVideoLimit() {
        val s = settings
        if (!s.longVideoLimitEnabled) return
        scope.launch {
            val now = ZonedDateTime.now()
            val saved = withContext(Dispatchers.IO) { container.usage.watchTotal(now.toLocalDate(), WatchKind.LONG_FORM) }
            val watched = saved + longTracker.openDurationMs(System.currentTimeMillis())
            val decision = LongVideoPolicy.evaluate(s.longVideoLimitEnabled, s.longVideoLimitMinutes, watched, now)
            if (!decision.blocked || !longVideo) return@launch
            if (SystemClock.uptimeMillis() < longQuietUntil || overlay.isShowing) return@launch
            longQuietUntil = SystemClock.uptimeMillis() + BLOCK_QUIET_MS
            // Home rather than Back: Back on a watch page only shrinks it into the still-playing miniplayer.
            performGlobalAction(GLOBAL_ACTION_HOME)
            overlay.showLongVideoBlock(decision)
            setLongVideo(false)
        }
    }

    private fun onReelCounted(platform: Platform, at: Long) {
        scope.launch {
            withContext(Dispatchers.IO) { container.usage.recordReel(platform, at) }
            MindPillWidgetProvider.requestUpdate(this@MindPillAccessibilityService)
            enforceBlocks(platform)
        }
    }

    private fun enforceBlocks(platform: Platform) {
        scope.launch {
            val now = ZonedDateTime.now()
            val s = settings
            val config = s.blockConfig(schedules)
            val (count, recent) = withContext(Dispatchers.IO) {
                val count = container.usage.countOn(now.toLocalDate())
                val recent = if (s.cooldownEnabled) {
                    container.usage.reelTimesSince(System.currentTimeMillis() - config.cooldown.windowMillis)
                } else {
                    emptyList()
                }
                count to recent
            }
            val decision = BlockEngine.evaluate(config, now, count, recent)
            if (!decision.blocked || surface != platform) return@launch
            if (SystemClock.uptimeMillis() < blockQuietUntil || overlay.isShowing) return@launch
            blockQuietUntil = SystemClock.uptimeMillis() + BLOCK_QUIET_MS
            performGlobalAction(GLOBAL_ACTION_BACK)
            overlay.showBlock(decision, platform)
            setSurface(null)
        }
    }

    private fun saveWatch(segment: WatchSegment) {
        scope.launch(Dispatchers.IO) { container.usage.recordWatch(segment) }
    }

    private fun onTick() {
        val now = System.currentTimeMillis()
        watchTracker.flush(now)?.let(::saveWatch)
        longTracker.flush(now)?.let(::saveWatch)
        surface?.let { p ->
            if (isReelSurfaceVisible(p)) enforceBlocks(p) else setSurface(null)
        }
        if (longVideo) {
            if (isLongVideoVisible()) enforceLongVideoLimit() else setLongVideo(false)
        }
        val today = LocalDate.now()
        if (today != lastDay) {
            lastDay = today
            MindPillWidgetProvider.requestUpdate(this)
        }
    }

    // ---- 18+ Shield -------------------------------------------------------------------------

    private fun handleShield(event: AccessibilityEvent, pkg: String) {
        val nowUp = SystemClock.uptimeMillis()
        if (nowUp < shieldQuietUntil || overlay.isShowing) return
        if (isTransientPackage(pkg)) return

        val type = event.eventType
        val isBrowser = SurfaceIds.browserUrlBars.containsKey(pkg)
        val className = event.className?.toString().orEmpty()
        val looksLikeWeb = className.contains("WebView") || className.contains("webkit")
        val urgent = type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED || type == AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED
        if (!isBrowser && !looksLikeWeb && type != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return

        val last = lastShieldScanAt[pkg] ?: 0L
        if (!urgent && nowUp - last < SHIELD_SCAN_MS) return
        lastShieldScanAt[pkg] = nowUp

        val candidates = ArrayList<CharSequence>(8)
        event.text?.let { candidates.addAll(it.filterNotNull()) }
        event.contentDescription?.let(candidates::add)
        val root = rootInActiveWindow
        if (root != null && root.packageName?.toString() == pkg) {
            if (isBrowser) {
                for (id in SurfaceIds.urlBarIds(pkg)) {
                    root.findAccessibilityNodeInfosByViewId(id).orEmpty().forEach { node ->
                        node.text?.let(candidates::add)
                    }
                }
            }
            collectWebViewTitles(root, candidates)
        }

        for (text in candidates) {
            val match = shield.match(text.toString())
            if (match != null) {
                triggerShield()
                return
            }
        }
    }

    /** Bounded breadth-first scan for WebView nodes; their text is usually the page title or URL. */
    private fun collectWebViewTitles(root: AccessibilityNodeInfo, out: MutableList<CharSequence>) {
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var visited = 0
        while (queue.isNotEmpty() && visited < MAX_NODES) {
            val node = queue.poll() ?: break
            visited++
            val cls = node.className?.toString().orEmpty()
            if (cls.contains("WebView")) {
                node.text?.let(out::add)
                node.contentDescription?.let(out::add)
                continue
            }
            for (i in 0 until node.childCount) node.getChild(i)?.let(queue::add)
        }
    }

    private fun triggerShield() {
        shieldQuietUntil = SystemClock.uptimeMillis() + SHIELD_QUIET_MS
        performGlobalAction(GLOBAL_ACTION_BACK)
        overlay.showShield(if (settings.shieldStrict) STRICT_SECONDS else 0)
    }

    private fun isTransientPackage(pkg: String): Boolean =
        pkg == "com.android.systemui" || pkg.contains("inputmethod") || pkg.contains("keyboard")

    override fun onInterrupt() = Unit

    override fun onUnbind(intent: Intent?): Boolean {
        shutdown()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        shutdown()
        scope.cancel()
        super.onDestroy()
    }

    private var shutDown = false

    private fun shutdown() {
        if (shutDown) return
        shutDown = true
        if (::container.isInitialized) {
            val now = System.currentTimeMillis()
            listOfNotNull(watchTracker.update(null, now), longTracker.update(null, now)).forEach { seg ->
                CoroutineScope(Dispatchers.IO).launch { container.usage.recordWatch(seg) }
            }
        }
        handler.removeCallbacksAndMessages(null)
        if (::overlay.isInitialized) overlay.dismiss()
        runCatching { unregisterReceiver(screenReceiver) }
        tickerJob?.cancel()
        LiveState.activeSurface.value = null
        LiveState.accessibilityConnected.value = false
    }

    private companion object {
        const val TICK_MS = 30_000L
        const val SURFACE_CHECK_MS = 450L
        const val SHIELD_SCAN_MS = 700L
        const val SHIELD_QUIET_MS = 4_000L
        const val BLOCK_QUIET_MS = 2_500L
        const val MAX_NODES = 400
        const val STRICT_SECONDS = 30
    }
}
