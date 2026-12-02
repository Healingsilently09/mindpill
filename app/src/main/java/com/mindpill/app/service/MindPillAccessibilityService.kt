package com.mindpill.app.service

import com.mindpill.app.security.SecureFile
import android.accessibilityservice.AccessibilityService
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Rect
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.core.content.ContextCompat
import com.mindpill.app.AppContainer
import com.mindpill.app.LiveState
import com.mindpill.app.appContainer
import com.mindpill.app.data.settings.AppSettings
import com.mindpill.app.domain.BlockEngine
import com.mindpill.app.domain.IdleTickerGate
import com.mindpill.app.domain.LongVideoDetector
import com.mindpill.app.domain.LongVideoPolicy
import com.mindpill.app.domain.Platform
import com.mindpill.app.domain.ReelCardClassifier
import com.mindpill.app.domain.VideoGate
import com.mindpill.app.diagnostics.CountingLog
import com.mindpill.app.domain.FrameBudget
import kotlinx.coroutines.channels.Channel
import com.mindpill.app.domain.ReelFingerprint
import com.mindpill.app.domain.Schedule
import com.mindpill.app.domain.ShieldMatcher
import com.mindpill.app.domain.SwipeCounter
import com.mindpill.app.domain.WatchKind
import com.mindpill.app.domain.WatchSegment
import com.mindpill.app.domain.WatchTimeTracker
import com.mindpill.app.clock.TimerEngine
import com.mindpill.app.domain.clock.TimerBoard
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import com.mindpill.app.widget.MindPillWidgetProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.ZonedDateTime
import java.util.ArrayDeque

/**
 * Counts Reels/Shorts swipes and watch time, tracks long-form YouTube separately, enforces Block
 * locks, and runs the 18+ Shield over browser address bars, titles and in-app web views.
 * All processing is on-device.
 *
 * Battery: no timers run unless the screen is on and a tracked feed or video is visible
 * ([IdleTickerGate]); events from untracked apps are dropped at the door; Shield scans run one at
 * a time off the main thread; every traversed node is recycled.
 */
class MindPillAccessibilityService : AccessibilityService() {

    /** A failure in one job (a database hiccup, an app changing its views) never stops counting or crashes the service. */
    private val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.Main.immediate +
            CoroutineExceptionHandler { _, e -> CountingLog.add("error ${e.javaClass.simpleName}: ${e.message?.take(80)}") },
    )
    private val handler = Handler(Looper.getMainLooper())

    /** One Shield scan at a time, off the main thread (node IPC and matching). */
    @OptIn(ExperimentalCoroutinesApi::class)
    private val shieldDispatcher = Dispatchers.Default.limitedParallelism(1)
    private var shieldJob: Job? = null

    /**
     * Reading a settled reel card happens here, one card at a time, off the main thread (where the
     * floating pill and the Dynamic Island draw) and at most [NODES_PER_FRAME] node fetches per
     * frame, so the watched app's UI thread, which answers every fetch, keeps its frames too.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    private val nodeDispatcher = Dispatchers.Default.limitedParallelism(1)
    private val cardBudget = FrameBudget(perFrame = NODES_PER_FRAME, clock = SystemClock::uptimeMillis)
    private val shieldBudget = FrameBudget(perFrame = NODES_PER_FRAME, clock = SystemClock::uptimeMillis)

    /**
     * Everything that changes the swipe counter, strictly in the order it happened: scrolls (a
     * settled one waits for its card to be read in the background), leaving the feed, leaving the
     * app. Before, mid-swipe events and app exits ran at once while a settled card was still being
     * read, so they could overtake it and the counter saw the swipes out of order.
     */
    private val counterOps = Channel<CounterOp>(Channel.UNLIMITED)

    private sealed interface CounterOp {
        /** [source] is the settled pager (its card is read first); null for in-flight events. */
        class Scroll(val platform: Platform, val from: Int, val to: Int, val at: Long, val source: AccessibilityNodeInfo?) : CounterOp
        class SurfaceLeft(val platform: Platform, val at: Long) : CounterOp
        class AppExit(val platform: Platform) : CounterOp
        /** A position-less swipe finished (its burst of scroll events went quiet). */
        class IndexlessSwipe(val platform: Platform, val at: Long, val forward: Boolean?) : CounterOp
    }

    /** A new reel whose player wasn't attached yet when it settled: looked at again shortly. */
    private class Pending(val id: Long, val platform: Platform, val index: Int, val at: Long, val source: AccessibilityNodeInfo)
    private var pending: Pending? = null
    private var pendingIds = 0L

    /** Whether a scrolled list (by node identity) sits inside a reel card; saves re-walking its parents on every event. */
    private val pagerVerdicts = object : LinkedHashMap<Int, Boolean>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Int, Boolean>?) = size > 16
    }

    /** Counted reels waiting to be written (batched: one encrypted transaction for a quick run of swipes). */
    private val reelWrites = Channel<Pair<Platform, Long>>(Channel.UNLIMITED)

    /** The social app last in the foreground, so leaving it can clear its swipe memory. */
    private var foregroundSocial: Platform? = null

    private lateinit var container: AppContainer
    private lateinit var overlay: BlockOverlayController

    @Volatile private var settings = AppSettings()
    @Volatile private var schedules: List<Schedule> = emptyList()
    @Volatile private var shield: ShieldMatcher = ShieldMatcher.withBuiltIns()

    private val swipeCounter = SwipeCounter()
    private val watchTracker = WatchTimeTracker()
    private val longTracker = WatchTimeTracker(kind = WatchKind.LONG_FORM)
    private var longVideo = false
    private var longQuietUntil = 0L
    private var surface: Platform? = null
    private var pendingSurfaceCheck: Platform? = null
    private var lastSurfaceCheckAt = 0L
    private val lastShieldScanAt = HashMap<String, Long>()
    @Volatile private var shieldQuietUntil = 0L
    private var blockQuietUntil = 0L

    private var screenOn = true
    private val tickerGate = IdleTickerGate()
    private var tickerJob: Job? = null

    private val systemReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    screenOn = false
                    setSurface(null)
                    setLongVideo(false)
                    updateTicker()
                }
                Intent.ACTION_SCREEN_ON -> {
                    screenOn = true
                    // The next event from a feed re-detects the surface and restarts the ticker.
                    updateTicker()
                }
                // Midnight and clock changes: refresh the widget without any polling.
                Intent.ACTION_DATE_CHANGED, Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED ->
                    MindPillWidgetProvider.requestUpdate(this@MindPillAccessibilityService)
            }
        }
    }

    private val surfaceCheck = Runnable {
        val p = pendingSurfaceCheck ?: return@Runnable
        pendingSurfaceCheck = null
        lastSurfaceCheckAt = SystemClock.uptimeMillis()
        val shorts = isReelSurfaceVisible(p)
        setSurface(if (shorts) p else null)
        // A YouTube screen is either Shorts (quick browse) or a regular video (deep dive), never
        // both. The regular-video check can walk part of the window, so it runs off the main thread.
        if (p != Platform.YOUTUBE || shorts) {
            setLongVideo(false)
        } else {
            longVideoJob?.cancel()
            longVideoJob = scope.launch {
                val how = withContext(nodeDispatcher) {
                    try {
                        longVideoOnScreen()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        null
                    }
                }
                if ((how != null) != longVideo) CountingLog.add(if (how != null) "YOUTUBE long video on ($how)" else "YOUTUBE long video off")
                setLongVideo(how != null)
            }
        }
    }
    private var longVideoJob: Job? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        container = appContainer
        overlay = BlockOverlayController(this)
        scope.launch { processCounterOps() }
        scope.launch { writeReels() }
        LiveState.accessibilityConnected.value = true
        screenOn = getSystemService(PowerManager::class.java)?.isInteractive ?: true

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
        // A study session starting while a feed is open locks it right away.
        scope.launch {
            TimerEngine.timers.map { TimerBoard.studyEndsAt(it, System.currentTimeMillis()) }.distinctUntilChanged().collect { until ->
                if (until != null) surface?.let(::enforceBlocks)
            }
        }
        // Pick up the swipe memory from before a restart (process death, reboot, service toggled):
        // reels seen moments ago still don't count again.
        scope.launch {
            val saved = withContext(Dispatchers.IO) { runCatching { memoryFile.readText() }.getOrNull() }
            if (saved != null) swipeCounter.restore(saved, System.currentTimeMillis())
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_DATE_CHANGED)
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
        }
        ContextCompat.registerReceiver(this, systemReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        // No ticker yet: it starts only when a tracked feed or video becomes visible.
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        event ?: return
        val pkg = event.packageName?.toString() ?: return
        if (pkg == packageName) return
        val type = event.eventType

        val platform = Platform.fromPackage(pkg)
        if (platform != null && type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            // Switched straight from one social app to the other: the first one was left.
            foregroundSocial?.takeIf { it != platform }?.let { counterOps.trySend(CounterOp.AppExit(it)) }
            foregroundSocial = platform
        }
        if (platform != null) {
            handleSocialEvent(event, platform)
            if (settings.shieldEnabled) maybeScanShield(event, pkg, type) // in-app browsers inside IG/YT
            return
        }

        // Untracked app. The only thing worth doing cheaply: notice we left a feed, and the app.
        if (type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED && !isTransientPackage(pkg)) {
            // Phones (Realme/OPPO/OnePlus, Xiaomi, Samsung...) put their own small windows on top:
            // floating windows, side bars, popups, Google's sign-in sheet. Each sends this event,
            // and treating it as "you left" reset the swipe memory between every Short, so after
            // the first one nothing counted. You've only left if the app's own window is gone.
            val social = foregroundSocial
            if (social != null && stillOnScreen(social)) {
                CountingLog.add("window $pkg over ${social.name}: not an exit")
            } else {
                setSurface(null)
                setLongVideo(false)
                // Home or another app: the next visit is a new session (feeds reload and re-index).
                // System sheets on top of the app (share chooser, permission prompts) are not an exit.
                if (pkg !in SYSTEM_SHEETS) {
                    social?.let {
                        CountingLog.add("left ${it.name} for $pkg")
                        counterOps.trySend(CounterOp.AppExit(it))
                    }
                    foregroundSocial = null
                    saveSwipeMemorySoon()
                }
            }
        }
        if (settings.shieldEnabled) maybeScanShield(event, pkg, type)
    }

    // ---- Reels / Shorts ---------------------------------------------------------------------

    private fun handleSocialEvent(event: AccessibilityEvent, platform: Platform) {
        when (event.eventType) {
            AccessibilityEvent.TYPE_VIEW_SCROLLED -> {
                // Scrolling in an app means it's the one in front, even if its window event was
                // missed (the service restarted while it was open). Without this, a popup from
                // another app looked like leaving it and dropped the feed.
                if (foregroundSocial != platform) {
                    foregroundSocial?.let { counterOps.trySend(CounterOp.AppExit(it)) }
                    foregroundSocial = platform
                }
                val source = event.source
                val viewId = source?.viewIdResourceName
                val className = event.className?.toString().orEmpty()
                // A known Reels/Shorts pager id, or (ids change between app versions) a pager-like
                // list that fills the screen. Comment sheets, share rows, profile grids and home
                // feeds are smaller lists and never count.
                // Fallback when the feed's surface hasn't been recognised yet (surface null, e.g. new
                // view ids): a full-screen vertical pager whose page itself fills the screen. Home
                // and search feeds also fill the screen but hold many small items, so they don't pass.
                val pagerLike = (className.contains("ViewPager") || className.contains("RecyclerView")) &&
                    source != null && !isHorizontal(event)
                val fromPager = SurfaceIds.isReelPager(platform, viewId) ||
                    (pagerLike && surface == platform && isFullScreenPager(source!!)) ||
                    (pagerLike && surface == null && isFullScreenPager(source!!) && hasFullScreenPage(source))
                if (!fromPager) {
                    if (surface == platform) CountingLog.add("${platform.name} scroll ignored: ${viewId?.substringAfter(":id/") ?: "-"} ${className.substringAfterLast('.')} ${event.fromIndex}->${event.toIndex}")
                    source?.recycleCompat()
                    requestSurfaceCheck(platform)
                    return
                }
                if (surface != platform) setSurface(platform)
                val now = System.currentTimeMillis()
                // Study Mode: the feeds are locked and nothing counts (no stray Short sneaks in).
                if (TimerEngine.studyEndsAt() != null) {
                    source?.recycleCompat()
                    return
                }
                val from = event.fromIndex
                val to = event.toIndex
                if (from < 0 && to < 0) {
                    // No positions at all (YouTube's current Shorts player): one swipe arrives as a
                    // quick burst of events. Wait until it goes quiet, then identify the Short on
                    // screen and count it once (see onIndexlessSwipe).
                    source?.recycleCompat()
                    scheduleIndexlessSettle(platform, scrollDeltaY(event), event.scrollY, event.maxScrollY)
                    return
                }
                val settled = from >= 0 && (to < 0 || to == from) || (from < 0 && to >= 0)
                if (!settled || source == null) {
                    // Mid-swipe (or no node): nothing to identify; the counter just tracks the motion.
                    source?.recycleCompat()
                    counterOps.trySend(CounterOp.Scroll(platform, from, to, now, source = null))
                    return
                }
                // Settled on a reel: its card is read in the background (budgeted), then counted
                // here on the main thread, in the order the swipes happened.
                counterOps.trySend(CounterOp.Scroll(platform, from, to, now, source))
            }
            // Content changes are noisy; they only schedule one throttled surface check.
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED,
            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED -> requestSurfaceCheck(platform)
        }
    }

    private var indexlessPlatform: Platform? = null
    /** When the current burst of position-less scroll events began (uptime ms; 0 = no burst). */
    private var indexlessBurstStart = 0L
    /** Signal 1: net vertical scroll the events reported (> 0 forward, < 0 back up, 0 unknown). */
    private var indexlessDeltaY = 0
    /** Signal 2: the scrolled view's own offset at the first and the latest event (-1 = not reported). */
    private var indexlessFirstScrollY = -1
    private var indexlessLastScrollY = -1
    /** Signal 3: where the pages were on screen while the swipe moved them (+1 forward, -1 back, 0 unknown). */
    @Volatile private var indexlessVisualDir = 0
    private var visualJob: Job? = null

    private val indexlessSettle = Runnable {
        val p = indexlessPlatform ?: return@Runnable
        val scrolled = if (indexlessFirstScrollY >= 0 && indexlessLastScrollY >= 0) indexlessLastScrollY - indexlessFirstScrollY else 0
        // The first signal that says anything decides; none = unknown, and an unknown direction
        // never adds a count for a Short already seen or unreadable (see onIndexlessSwipe).
        val sign = when {
            indexlessDeltaY != 0 -> indexlessDeltaY
            scrolled != 0 -> scrolled
            else -> indexlessVisualDir
        }
        val forward = when {
            sign > 0 -> true
            sign < 0 -> false
            else -> null
        }
        CountingLog.add("${p.name} swipe direction: dY=$indexlessDeltaY scrollY=$scrolled pages=$indexlessVisualDir -> ${forward ?: "?"}")
        indexlessBurstStart = 0L
        indexlessDeltaY = 0
        indexlessFirstScrollY = -1
        indexlessLastScrollY = -1
        indexlessVisualDir = 0
        counterOps.trySend(CounterOp.IndexlessSwipe(p, System.currentTimeMillis(), forward))
    }

    /** How far the event scrolled vertically (Android 9+; 0 when the app doesn't say). */
    private fun scrollDeltaY(event: AccessibilityEvent): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) event.scrollDeltaY else 0

    /**
     * Restarts the quiet timer on every event of a position-less swipe, so it fires once the burst
     * ends, but never later than [INDEXLESS_MAX_WAIT_MS] after the burst began: an app that keeps
     * sending scroll events (autoplay, an animated overlay) would otherwise postpone the settle
     * forever and the count would freeze. At the burst's first event it also starts watching the
     * pages move, the direction signal that works even when the app reports no scroll amounts.
     */
    private fun scheduleIndexlessSettle(platform: Platform, deltaY: Int, scrollY: Int, maxScrollY: Int) {
        val now = SystemClock.uptimeMillis()
        if (indexlessBurstStart == 0L || indexlessPlatform != platform) {
            indexlessBurstStart = now
            indexlessDeltaY = 0
            indexlessFirstScrollY = -1
            indexlessLastScrollY = -1
            indexlessVisualDir = 0
            visualJob?.cancel()
            visualJob = scope.launch {
                val dir = withContext(nodeDispatcher) {
                    try {
                        pagesMoving(platform)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        0
                    }
                }
                indexlessVisualDir = dir
            }
        }
        indexlessDeltaY += deltaY
        if (maxScrollY > 0 && scrollY >= 0) {
            if (indexlessFirstScrollY < 0) indexlessFirstScrollY = scrollY
            indexlessLastScrollY = scrollY
        }
        indexlessPlatform = platform
        handler.removeCallbacks(indexlessSettle)
        val untilCap = indexlessBurstStart + INDEXLESS_MAX_WAIT_MS - now
        handler.postDelayed(indexlessSettle, minOf(INDEXLESS_QUIET_MS, untilCap).coerceAtLeast(0L))
    }

    /**
     * Which way the pages are moving, read from the screen itself: while a swipe is in motion two
     * pages are visible. The one covering most of the screen is the Short being left; if the
     * other one sits below it, the next Short is coming up (forward, +1); above it, you're going
     * back (-1). Looks a few times in the first ~150 ms (until two pages are visible); 0 if it
     * can't tell. A handful of fetches, off the main thread.
     */
    private suspend fun pagesMoving(platform: Platform): Int {
        // Where each visible page is (by node identity) at each look. Two looks of the same page
        // tell which way it is actually moving: up = the next Short is coming (forward), down =
        // going back. Only if no page visibly moved does it fall back to the page layout.
        var previous: Map<Int, Int>? = null
        var layoutGuess = 0
        repeat(DIRECTION_SAMPLES) { attempt ->
            if (attempt > 0) delay(DIRECTION_SAMPLE_GAP_MS)
            val window = appRoot(platform.packageName) ?: return layoutGuess
            val pages = HashMap<Int, Rect>(4)
            try {
                for (id in SurfaceIds.pageIds(platform)) {
                    val nodes = window.findAccessibilityNodeInfosByViewId(id).orEmpty()
                    for (node in nodes) {
                        if (node.isVisibleToUser) {
                            val r = Rect()
                            node.getBoundsInScreen(r)
                            if (r.width() > 0 && r.height() > 0) pages[node.hashCode()] = r
                        }
                        node.recycleCompat()
                    }
                    if (pages.isNotEmpty()) break
                }
            } finally {
                window.recycleCompat()
            }
            val tops = pages.mapValues { it.value.top }
            previous?.let { before ->
                // Sum of how far each page seen both times moved (screen pixels, down = positive).
                val moved = tops.entries.sumOf { (k, top) -> before[k]?.let { top - it } ?: 0 }
                if (moved <= -MIN_PAGE_MOTION_PX) return 1
                if (moved >= MIN_PAGE_MOTION_PX) return -1
            }
            previous = tops
            if (pages.size >= 2 && layoutGuess == 0) {
                val sorted = pages.values.sortedByDescending { it.width().toLong() * it.height() }
                layoutGuess = if (sorted[1].centerY() > sorted[0].centerY()) 1 else -1
            }
        }
        return layoutGuess
    }

    /**
     * Texts of the player now on screen, for [ReelFingerprint.ofPlayer]: the app's own window,
     * visible nodes only (the prefetched next Short is off screen and skipped), at most
     * [MAX_PLAYER_NODES] nodes and [NODES_PER_FRAME] fetches per frame. Text only, not content
     * descriptions (those carry live like/comment counts).
     */
    private class PlayerRead(val texts: List<String>, val all: List<String>, val hasVideo: Boolean)

    private suspend fun playerTexts(platform: Platform, budget: FrameBudget): PlayerRead {
        val window = appRoot(platform.packageName) ?: return PlayerRead(emptyList(), emptyList(), hasVideo = false)
        // Scope the read to the Short's own page: the visible, full-screen player page. Only when
        // the app's ids aren't found does it fall back to the whole window.
        val page = try {
            visiblePage(window, platform, budget)
        } catch (e: CancellationException) {
            window.recycleCompat()
            throw e
        } catch (e: Exception) {
            null
        }
        val root = page ?: window
        if (page != null) window.recycleCompat()
        val texts = ArrayList<String>(16)
        val all = ArrayList<String>(24)
        var hasVideo = false
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var visited = 0
        try {
            while (queue.isNotEmpty() && visited < MAX_PLAYER_NODES) {
                val node = queue.poll() ?: break
                visited++
                try {
                    if (!node.isVisibleToUser) continue
                    // A real video surface on screen (TextureView / SurfaceView), not just a view
                    // whose id mentions media: photo posts have the latter too.
                    if (!hasVideo && ReelCardClassifier.isVideoClass(node.className?.toString())) hasVideo = true
                    node.text?.toString()?.let { texts.add(it); all.add(it) }
                    node.contentDescription?.toString()?.let(all::add)
                    budget.await()
                    val n = node.childCount
                    for (i in 0 until n) {
                        budget.await()
                        node.getChild(i)?.let(queue::add)
                    }
                } finally {
                    node.recycleCompat()
                }
            }
        } finally {
            while (queue.isNotEmpty()) queue.poll()?.recycleCompat()
        }
        return PlayerRead(texts, all, hasVideo)
    }

    /**
     * The player page now on screen: of the views with the app's page ids, the visible one that
     * covers most of the screen (the prefetched pages above and below are off screen). Null if none.
     */
    private suspend fun visiblePage(window: AccessibilityNodeInfo, platform: Platform, budget: FrameBudget): AccessibilityNodeInfo? {
        val dm = resources.displayMetrics
        val screen = Rect(0, 0, dm.widthPixels, dm.heightPixels)
        val bounds = Rect()
        for (id in SurfaceIds.pageIds(platform)) {
            budget.await()
            val nodes = window.findAccessibilityNodeInfosByViewId(id).orEmpty()
            var best: AccessibilityNodeInfo? = null
            var bestArea = 0
            for (node in nodes) {
                var keep = false
                if (node.isVisibleToUser) {
                    node.getBoundsInScreen(bounds)
                    val area = if (bounds.intersect(screen)) bounds.width() * bounds.height() else 0
                    if (area > bestArea && ReelCardClassifier.isFullScreenPager(bounds.width(), bounds.height(), dm.widthPixels, dm.heightPixels)) {
                        best?.recycleCompat()
                        best = node
                        bestArea = area
                        keep = true
                    }
                }
                if (!keep) node.recycleCompat()
            }
            if (best != null) return best
        }
        return null
    }

    /** Applies [counterOps] in order; a settled card is read off the main thread first. */
    private suspend fun processCounterOps() {
        for (op in counterOps) {
            try {
                applyCounterOp(op)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // One bad event never stops counting for the rest of the session.
                CountingLog.add("op failed ${e.javaClass.simpleName}: ${e.message?.take(80)}")
            }
        }
    }

    private suspend fun applyCounterOp(op: CounterOp) {
        when (op) {
            is CounterOp.SurfaceLeft -> swipeCounter.onSurfaceLeft(op.platform, op.at)
            is CounterOp.AppExit -> swipeCounter.onAppExit(op.platform).also { CountingLog.add("${op.platform.name} memory reset (left the app)") }
            is CounterOp.IndexlessSwipe -> {
                if (TimerEngine.studyEndsAt() != null) return
                val platform = op.platform
                suspend fun read(): PlayerRead = withContext(nodeDispatcher) {
                    try {
                        playerTexts(platform, cardBudget)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        PlayerRead(emptyList(), emptyList(), hasVideo = false)
                    }
                }
                var player = read()
                // Only a Short with a real video counts (YouTube also mixes image posts into the
                // Shorts feed). A player attaching a moment late gets one more look.
                var verdict = videoGate.firstLook(platform, player.hasVideo)
                if (verdict == VideoGate.Verdict.RECHECK && op.forward != false) {
                    delay(RECHECK_FIRST_MS)
                    player = read()
                    verdict = videoGate.recheck(platform, player.hasVideo, last = true)
                }
                // Identity and ad check from the final read: by then the page has settled, while
                // the first read can still show the previous Short's texts.
                val fingerprint = ReelFingerprint.ofPlayer(player.texts)
                val ad = ReelCardClassifier.isAd(player.all)
                val video = verdict == VideoGate.Verdict.VIDEO
                val counted = swipeCounter.onIndexlessSwipe(platform, op.at, fingerprint, countable = !ad && video, forward = op.forward)
                CountingLog.add(
                    "${platform.name} swipe (no positions) dir=${when (op.forward) { true -> "fwd"; false -> "back"; null -> "?" }} " +
                        "new=$counted text=${if (fingerprint != null) "yes" else "no"} ad=$ad video=$verdict",
                )
                saveSwipeMemorySoon()
                if (counted) onReelCounted(platform, op.at)
            }
            is CounterOp.Scroll -> {
                val source = op.source
                if (source == null) {
                    if (swipeCounter.onScroll(op.platform, op.from, op.to, op.at)) {
                        CountingLog.add("${op.platform.name} counted by position ${op.from}->${op.to}")
                        onReelCounted(op.platform, op.at)
                    }
                } else {
                    val card = withContext(nodeDispatcher) {
                        try {
                            visibleCardTexts(source, cardBudget, platform = op.platform)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            // The app changed its views mid-read: count by position only.
                            CardTexts(emptyList(), emptyList(), hasVideo = false)
                        }
                    }
                    onSettled(op, source, card)
                }
            }
        }
    }

    private fun onSettled(settle: CounterOp.Scroll, source: AccessibilityNodeInfo, card: CardTexts) {
        val platform = settle.platform
        // A previous card still waiting for its second look: if you moved on to another reel, it
        // counts. Apps send several settled events for the same reel; those don't resolve it.
        val index = if (settle.from >= 0) settle.from else settle.to
        val waiting = pending
        if (waiting != null && (waiting.platform != platform || waiting.index != index)) resolvePending(superseded = true)
        // Ads keep their place in the feed (so the steps around them stay right) but never count.
        val ad = ReelCardClassifier.isAd(card.all)
        val fingerprint = ReelFingerprint.of(card.content)
        val isNew = swipeCounter.onScroll(platform, settle.from, settle.to, settle.at, fingerprint, countable = !ad)
        CountingLog.add(
            "${platform.name} settle $index new=$isNew text=${if (fingerprint != null) "yes" else "no"} ad=$ad player=${card.hasVideo}",
        )
        saveSwipeMemorySoon()
        if (!isNew) {
            source.recycleCompat()
            return
        }
        // Photo posts never count either: only a card with a video player is a reel you watched.
        when (videoGate.firstLook(platform, card.hasVideo).also { CountingLog.add("${platform.name} video: $it") }) {
            VideoGate.Verdict.RECHECK -> {
                val p = Pending(++pendingIds, platform, index, settle.at, source)
                pending = p
                recheck(p, attempt = 1)
            }
            VideoGate.Verdict.VIDEO -> {
                source.recycleCompat()
                onReelCounted(platform, settle.at)
            }
            VideoGate.Verdict.NOT_VIDEO -> source.recycleCompat()
        }
    }

    /** Looks at a pending card again after the player had time to attach (300 ms, then 700 ms). */
    private fun recheck(p: Pending, attempt: Int) {
        scope.launch {
            delay(if (attempt == 1) RECHECK_FIRST_MS else RECHECK_LAST_MS - RECHECK_FIRST_MS)
            if (pending?.id != p.id) return@launch
            val hasVideo = withContext(nodeDispatcher) {
                runCatching { p.source.refresh() && visibleCardTexts(p.source, cardBudget, videoOnly = true, platform = p.platform).hasVideo }.getOrDefault(false)
            }
            if (pending?.id != p.id) return@launch
            when (videoGate.recheck(p.platform, hasVideo, last = attempt >= 2).also { CountingLog.add("${p.platform.name} second look $attempt: $it") }) {
                VideoGate.Verdict.VIDEO -> {
                    clearPending()
                    onReelCounted(p.platform, p.at)
                }
                VideoGate.Verdict.NOT_VIDEO -> clearPending()
                VideoGate.Verdict.RECHECK -> recheck(p, attempt + 1)
            }
        }
    }

    private fun resolvePending(superseded: Boolean) {
        val p = pending ?: return
        clearPending()
        if (superseded && videoGate.superseded(p.platform) == VideoGate.Verdict.VIDEO) onReelCounted(p.platform, p.at)
    }

    /**
     * Forgets the pending card. Its node is deliberately not recycled: a second look may be reading
     * it on the node thread right now, and recycling it (Android 12 and older) could hand that
     * read a reused node or crash it. The garbage collector frees it instead.
     */
    private fun clearPending() {
        pending = null
    }

    private fun requestSurfaceCheck(platform: Platform) {
        pendingSurfaceCheck = platform
        handler.removeCallbacks(surfaceCheck)
        val since = SystemClock.uptimeMillis() - lastSurfaceCheckAt
        handler.postDelayed(surfaceCheck, if (since >= SURFACE_CHECK_MS) 0 else SURFACE_CHECK_MS - since)
    }

    /**
     * The root of [pkg]'s own app window. Not simply the active window: while a heads-up
     * notification, the notification shade or a system dialog is on top, the active window belongs
     * to System UI, and checking that one made counting stall until it went away.
     */
    private fun appRoot(pkg: String): AccessibilityNodeInfo? {
        val active = rootInActiveWindow
        if (active != null) {
            if (active.packageName?.toString() == pkg) return active
            active.recycleCompat()
        }
        val list = runCatching { windows }.getOrNull().orEmpty()
        var found: AccessibilityNodeInfo? = null
        for (w in list) {
            if (found == null && w.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION) {
                val r = runCatching { w.root }.getOrNull()
                if (r != null && r.packageName?.toString() == pkg) found = r else r?.recycleCompat()
            }
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                @Suppress("DEPRECATION")
                w.recycle()
            }
        }
        return found
    }

    /** Whether [platform]'s own app window is still on screen (under a popup or a floating window). */
    private fun stillOnScreen(platform: Platform): Boolean {
        val root = appRoot(platform.packageName) ?: return false
        root.recycleCompat()
        return true
    }

    /**
     * Reels/Shorts are on screen: one of their player/pager views is visible *and fills the
     * screen*. Just "visible" also matched the small Shorts shelf preview on YouTube's Home
     * feed, so Home counted as Shorts (the pill showed there and Home scrolls were taken for
     * swipes).
     */
    private fun isReelSurfaceVisible(platform: Platform): Boolean {
        val root = appRoot(platform.packageName) ?: return false
        val bounds = Rect()
        val dm = resources.displayMetrics
        return try {
            root.packageName?.toString() == platform.packageName &&
                SurfaceIds.containerIds(platform).any { id ->
                    root.findAccessibilityNodeInfosByViewId(id).anyThenRecycle { node ->
                        node.isVisibleToUser && run {
                            node.getBoundsInScreen(bounds)
                            ReelCardClassifier.isFullScreenPager(bounds.width(), bounds.height(), dm.widthPixels, dm.heightPixels)
                        }
                    }
                }
        } finally {
            root.recycleCompat()
        }
    }

    private fun setSurface(platform: Platform?) {
        if (platform == surface) return
        // Keep the feed's memory: a comment sheet or a quick app switch must not let reels you
        // already saw count again when you come back.
        surface?.let { counterOps.trySend(CounterOp.SurfaceLeft(it, System.currentTimeMillis())) }
        saveSwipeMemorySoon()
        CountingLog.add("surface ${surface?.name ?: "none"} -> ${platform?.name ?: "none"}")
        surface = platform
        watchTracker.update(platform, System.currentTimeMillis())?.let(::saveWatch)
        LiveState.activeSurface.value = platform
        if (platform != null) {
            if (settings.pillEnabled) FloatingOverlayService.start(this)
            enforceBlocks(platform)
        }
        updateTicker()
    }

    /**
     * Texts of the reel card currently on screen (creator, caption, audio), from the pager's most
     * visible child. Bounded (a few dozen nodes, once per settled swipe); every node is recycled.
     */
    private class CardTexts(val content: List<String>, val all: List<String>, val hasVideo: Boolean)

    private val videoGate = VideoGate()

    /** Reels and Shorts page vertically; a sideways scroll is a carousel or a tab strip. */
    private fun isHorizontal(event: AccessibilityEvent): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && event.scrollDeltaX != 0 && event.scrollDeltaY == 0

    /**
     * A list *inside* a reel card (a full-screen photo carousel, a list in a card), recognised by a
     * Reels/Shorts pager further up the tree. Swiping through it is not moving to another reel.
     */
    private fun isNestedList(node: AccessibilityNodeInfo): Boolean {
        var parent = node.parent
        var depth = 0
        try {
            while (parent != null && depth < MAX_PARENT_DEPTH) {
                val id = parent.viewIdResourceName
                if (SurfaceIds.isReelPager(Platform.INSTAGRAM, id) || SurfaceIds.isReelPager(Platform.YOUTUBE, id)) return true
                val up = parent.parent
                parent.recycleCompat()
                parent = up
                depth++
            }
            return false
        } finally {
            parent?.recycleCompat()
        }
    }

    /**
     * A full-screen vertical list that isn't nested in a reel card. Decided once per list (its
     * node identity) instead of walking up to [MAX_PARENT_DEPTH] parents on every scroll event.
     */
    private fun isFullScreenPager(node: AccessibilityNodeInfo): Boolean {
        // Bounds come with the node (no fetch) and can change as the list animates in, so they're
        // checked every time; only the structural "nested in a reel card" answer is remembered.
        if (!fillsScreen(node)) return false
        val key = node.hashCode()
        val nested = pagerVerdicts[key] ?: isNestedList(node).also { pagerVerdicts[key] = it }
        return !nested
    }

    /**
     * Whether one of the list's first visible items itself fills the screen, as a Reels/Shorts
     * page does (a home feed's items are a fraction of it). A few child fetches; only used while
     * the feed's surface isn't known.
     */
    private fun hasFullScreenPage(list: AccessibilityNodeInfo): Boolean {
        val bounds = Rect()
        val dm = resources.displayMetrics
        for (i in 0 until list.childCount.coerceAtMost(3)) {
            val child = list.getChild(i) ?: continue
            try {
                if (!child.isVisibleToUser) continue
                child.getBoundsInScreen(bounds)
                if (ReelCardClassifier.isFullScreenPager(bounds.width(), bounds.height(), dm.widthPixels, dm.heightPixels)) return true
            } finally {
                child.recycleCompat()
            }
        }
        return false
    }

    private fun fillsScreen(node: AccessibilityNodeInfo): Boolean {
        val bounds = Rect()
        node.getBoundsInScreen(bounds)
        val dm = resources.displayMetrics
        return ReelCardClassifier.isFullScreenPager(bounds.width(), bounds.height(), dm.widthPixels, dm.heightPixels)
    }

    /**
     * The pager's most visible child and its texts / player surface, breadth first. Every node
     * fetch takes one unit of [budget] (at most [NODES_PER_FRAME] per frame, then it waits for the
     * next frame). [videoOnly]: just look for the player (a second look at a pending card).
     */
    private suspend fun visibleCardTexts(
        pager: AccessibilityNodeInfo,
        budget: FrameBudget,
        videoOnly: Boolean = false,
        platform: Platform? = null,
    ): CardTexts {
        val bounds = Rect()
        var card: AccessibilityNodeInfo? = null
        var bestArea = 0
        budget.await()
        for (i in 0 until pager.childCount.coerceAtMost(6)) {
            budget.await()
            val child = pager.getChild(i) ?: continue
            child.getBoundsInScreen(bounds)
            val area = if (child.isVisibleToUser) bounds.width() * bounds.height() else 0
            if (area > bestArea) {
                card?.recycleCompat()
                card = child
                bestArea = area
            } else {
                child.recycleCompat()
            }
        }
        val root = card ?: return CardTexts(emptyList(), emptyList(), hasVideo = false)
        val out = ArrayList<String>(8)
        val all = ArrayList<String>(12)
        var hasVideo = false
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var visited = 0
        try {
            // Texts come from the first few dozen nodes; the search for a video surface may go deeper.
            while (queue.isNotEmpty() && visited < MAX_VIDEO_SEARCH_NODES && !(hasVideo && (videoOnly || out.size >= 8 || visited >= MAX_CARD_NODES))) {
                val node = queue.poll() ?: break
                visited++
                try {
                    val cls = node.className?.toString().orEmpty()
                    if (!hasVideo && ReelCardClassifier.isVideoSurface(cls, node.viewIdResourceName)) hasVideo = true
                    val text = if (!videoOnly && visited <= MAX_CARD_NODES) (node.text ?: node.contentDescription)?.toString() else null
                    if (text != null) {
                        all.add(text) // everything, buttons included, for spotting ads
                        if (!cls.contains("Button") && text.lowercase() !in GENERIC_LABELS && out.size < 8) out.add(text)
                    }
                    budget.await()
                    val n = node.childCount
                    for (i in 0 until n) {
                        budget.await()
                        node.getChild(i)?.let(queue::add)
                    }
                } finally {
                    node.recycleCompat()
                }
            }
        } finally {
            while (queue.isNotEmpty()) queue.poll()?.recycleCompat()
        }
        if (!hasVideo && platform != null) hasVideo = siblingPlayerVisible(pager, platform, budget)
        return CardTexts(out, all, hasVideo)
    }

    /**
     * YouTube draws every Short in one shared player (reel_watch_player) that sits *next to* the
     * pager, not inside each card, and Instagram does the same in some versions. Looking only
     * inside the card missed it, so Shorts looked like photo posts and the count froze. This looks
     * for a visible known player id around the pager (two levels up), then at the pager's direct
     * siblings for a video surface. A handful of budgeted fetches.
     */
    private suspend fun siblingPlayerVisible(pager: AccessibilityNodeInfo, platform: Platform, budget: FrameBudget): Boolean {
        budget.await()
        val parent = pager.parent ?: return false
        budget.await()
        val around = parent.parent ?: parent
        try {
            for (id in SurfaceIds.playerIds(platform)) {
                budget.await()
                val players = around.findAccessibilityNodeInfosByViewId(id).orEmpty()
                var found = false
                try {
                    for (player in players) {
                        // The player container must actually be showing video: a visible video
                        // surface (TextureView / SurfaceView) in it, not just the container (it
                        // stays on screen behind image posts too).
                        if (!found && player.isVisibleToUser && containsVideo(player, budget)) found = true
                    }
                } finally {
                    players.forEach { it.recycleCompat() }
                }
                if (found) return true
            }
            budget.await()
            for (i in 0 until parent.childCount.coerceAtMost(MAX_SIBLINGS)) {
                budget.await()
                val sibling = parent.getChild(i) ?: continue
                try {
                    if (sibling.isVisibleToUser && ReelCardClassifier.isVideoClass(sibling.className?.toString())) return true
                } finally {
                    sibling.recycleCompat()
                }
            }
            return false
        } finally {
            if (around !== parent) around.recycleCompat()
            parent.recycleCompat()
        }
    }

    /** Whether [node] is, or holds within a few levels, a visible video surface. A dozen fetches at most. */
    private suspend fun containsVideo(node: AccessibilityNodeInfo, budget: FrameBudget): Boolean {
        if (ReelCardClassifier.isVideoClass(node.className?.toString())) return true
        val queue = ArrayDeque<Pair<AccessibilityNodeInfo, Int>>()
        try {
            budget.await()
            for (i in 0 until node.childCount) {
                budget.await()
                node.getChild(i)?.let { queue.add(it to 1) }
            }
            var visited = 0
            while (queue.isNotEmpty() && visited < MAX_VIDEO_PROBE_NODES) {
                val (n, depth) = queue.removeFirst()
                visited++
                try {
                    if (n.isVisibleToUser && ReelCardClassifier.isVideoClass(n.className?.toString())) return true
                    if (depth < 3) {
                        budget.await()
                        for (i in 0 until n.childCount) {
                            budget.await()
                            n.getChild(i)?.let { queue.add(it to depth + 1) }
                        }
                    }
                } finally {
                    n.recycleCompat()
                }
            }
            return false
        } finally {
            while (queue.isNotEmpty()) queue.removeFirst().first.recycleCompat()
        }
    }

    // ---- Swipe memory across restarts --------------------------------------------------------

    private var saveJob: Job? = null
    /** Sealed with the Keystore master key: which cards were seen never sits on disk in the clear. */
    private val memoryFile by lazy { SecureFile(this, "swipe_memory.txt") }

    /** Saves the swipe memory a moment after activity settles (one small write, off the main thread). */
    private fun saveSwipeMemorySoon() {
        if (!swipeCounter.dirty) return
        saveJob?.cancel()
        saveJob = scope.launch {
            delay(SAVE_DELAY_MS)
            val text = swipeCounter.snapshot(System.currentTimeMillis())
            withContext(Dispatchers.IO) { runCatching { memoryFile.writeText(text) } }
        }
    }

    private fun saveSwipeMemoryNow() {
        saveJob?.cancel()
        val text = swipeCounter.snapshot(System.currentTimeMillis())
        runCatching { memoryFile.writeText(text) }
    }

    // ---- YouTube long-form videos ----------------------------------------------------------

    /** True when YouTube's regular player is on screen and expanded (watch page or fullscreen). */
    /**
     * Whether YouTube shows a regular video right now, and how it was recognised (null = no):
     *  1. a known player view (watch_player, player_view, ...) that is visible and wide; else
     *  2. a visible video surface (TextureView/SurfaceView) at least as wide as the player check
     *     wants and not inside a scrolling feed. Home and search feeds autoplay muted previews
     *     inside their list; the watch page's player sits above its list, so it passes. Newer
     *     YouTube versions renamed the player views, which made the known ids miss and watch time
     *     stop counting; the surface check doesn't depend on ids.
     */
    private fun longVideoOnScreen(): String? {
        val root = appRoot(Platform.YOUTUBE.packageName) ?: return null
        val dm = resources.displayMetrics
        val bounds = Rect()
        try {
            if (root.packageName?.toString() != Platform.YOUTUBE.packageName) return null
            for (id in SurfaceIds.longVideoPlayerIds()) {
                val hit = root.findAccessibilityNodeInfosByViewId(id).anyThenRecycle { node ->
                    node.isVisibleToUser && run {
                        node.getBoundsInScreen(bounds)
                        LongVideoDetector.isExpandedPlayer(bounds.width(), dm.widthPixels) && bounds.height() > 0
                    }
                }
                if (hit) return id.substringAfter(":id/")
            }
            // 2. Any wide, visible video surface that isn't a feed preview.
            val queue = ArrayDeque<AccessibilityNodeInfo>()
            for (i in 0 until root.childCount) root.getChild(i)?.let(queue::add)
            var visited = 0
            try {
                while (queue.isNotEmpty() && visited < MAX_LONG_VIDEO_PROBE) {
                    val node = queue.removeFirst()
                    visited++
                    try {
                        if (!node.isVisibleToUser) continue
                        val cls = node.className?.toString()
                        // Don't descend into lists: everything in them is feed content.
                        if (cls != null && (cls.contains("RecyclerView") || cls.contains("ListView"))) continue
                        if (ReelCardClassifier.isVideoClass(cls)) {
                            node.getBoundsInScreen(bounds)
                            if (LongVideoDetector.isExpandedPlayer(bounds.width(), dm.widthPixels) && bounds.height() >= dm.heightPixels * 0.2f) {
                                return "video surface"
                            }
                        }
                        for (i in 0 until node.childCount) node.getChild(i)?.let(queue::add)
                    } finally {
                        node.recycleCompat()
                    }
                }
            } finally {
                while (queue.isNotEmpty()) queue.removeFirst().recycleCompat()
            }
            return null
        } finally {
            root.recycleCompat()
        }
    }

    private fun setLongVideo(active: Boolean) {
        if (active == longVideo) return
        longVideo = active
        longTracker.update(if (active) Platform.YOUTUBE else null, System.currentTimeMillis())?.let(::saveWatch)
        if (active) enforceLongVideoLimit()
        updateTicker()
    }

    private fun enforceLongVideoLimit() {
        val s = settings
        // During a study session long videos are lessons: the deep-dive limit steps aside.
        if (!s.longVideoLimitEnabled || TimerEngine.studyEndsAt() != null) return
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

    /**
     * A reel counted: the pill shows it at once (LiveCounts), the limit is checked against that
     * live count, and the encrypted write is queued. Writes are batched (one transaction for a
     * quick run of swipes) and the home-screen widget is refreshed at most every few seconds.
     */
    private fun onReelCounted(platform: Platform, at: Long) {
        val n = LiveState.counts.counted(epochDayOf(at), platform)
        CountingLog.add("${platform.name} COUNTED -> $n")
        reelWrites.trySend(platform to at)
        enforceBlocks(platform)
    }

    private fun epochDayOf(at: Long) = java.time.Instant.ofEpochMilli(at).atZone(java.time.ZoneId.systemDefault()).toLocalDate().toEpochDay()

    /** Drains [reelWrites]: waits a moment for more swipes, writes them in one go, then the widget. */
    private suspend fun writeReels() {
        var widgetDueAt = 0L
        while (true) {
            val batch = arrayListOf(reelWrites.receive())
            try {
                delay(WRITE_BATCH_MS)
            } finally {
                // Written even if the service is going away mid-wait: a counted reel is never lost.
                while (true) batch.add(reelWrites.tryReceive().getOrNull() ?: break)
                withContext(NonCancellable + Dispatchers.IO) { runCatching { container.usage.recordReels(batch) } }
            }
            // Signed in: back up while you scroll too, not only when MindPill is opened or closed
            // (at most every 15 minutes; nothing happens until a backup passphrase exists).
            (application as com.mindpill.app.MindPillApp).appScope.launch { runCatching { container.auth.syncIfDue() } }
            // Widget: trailing refresh, at most one broadcast per WIDGET_MIN_MS while you swipe.
            val now = SystemClock.uptimeMillis()
            if (now >= widgetDueAt) {
                widgetDueAt = now + WIDGET_MIN_MS
                scope.launch {
                    delay(WIDGET_MIN_MS)
                    MindPillWidgetProvider.requestUpdate(this@MindPillAccessibilityService)
                }
            }
        }
    }

    private fun enforceBlocks(platform: Platform) {
        scope.launch {
            val now = ZonedDateTime.now()
            val s = settings
            val config = s.blockConfig(schedules).copy(studyUntil = TimerEngine.studyEndsAt())
            val (count, recent) = withContext(Dispatchers.IO) {
                // This platform's own count: Instagram and YouTube limits are independent. The
                // live count includes reels whose batched write hasn't landed yet.
                val day = now.toLocalDate()
                val stored = container.usage.countOn(day, platform)
                LiveState.counts.sawDb(day.toEpochDay(), platform, stored)
                val count = LiveState.counts.current(day.toEpochDay(), platform)
                val recent = if (s.cooldownEnabled) {
                    container.usage.reelTimesSince(System.currentTimeMillis() - config.cooldown.windowMillis)
                } else {
                    emptyList()
                }
                count to recent
            }
            val decision = BlockEngine.evaluate(config, now, platform, count, recent)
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

    // ---- Idle-aware ticker -----------------------------------------------------------------

    /** Starts the 30 s ticker only while the screen is on and a feed/video is visible; stops it otherwise. */
    private fun updateTicker() {
        when (tickerGate.update(screenOn, surface != null, longVideo)) {
            IdleTickerGate.Transition.START -> {
                tickerJob?.cancel()
                tickerJob = scope.launch {
                    while (isActive) {
                        delay(TICK_MS)
                        onTick()
                    }
                }
            }
            IdleTickerGate.Transition.STOP -> {
                tickerJob?.cancel()
                tickerJob = null
            }
            IdleTickerGate.Transition.NONE -> Unit
        }
    }

    private fun onTick() {
        val now = System.currentTimeMillis()
        watchTracker.flush(now)?.let(::saveWatch)
        longTracker.flush(now)?.let(::saveWatch)
        surface?.let { p ->
            if (isReelSurfaceVisible(p)) enforceBlocks(p) else setSurface(null)
        }
        if (longVideo) {
            scope.launch {
                val still = withContext(nodeDispatcher) { runCatching { longVideoOnScreen() != null }.getOrDefault(false) }
                if (still) enforceLongVideoLimit() else setLongVideo(false)
            }
        }
    }

    // ---- 18+ Shield -------------------------------------------------------------------------

    /**
     * Cheap, main-thread triage; the window scan itself runs on [shieldDispatcher].
     * Non-browser apps are only scanned on window changes (to find in-app web views) or when the
     * event itself comes from a web view; their content-change noise is ignored.
     */
    private fun maybeScanShield(event: AccessibilityEvent, pkg: String, type: Int) {
        if (isTransientPackage(pkg)) return
        val isBrowser = SurfaceIds.browserUrlBars.containsKey(pkg)
        val className = event.className?.toString().orEmpty()
        val fromWebView = className.contains("WebView") || className.contains("webkit")
        val windowChange = type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
        if (!isBrowser && !fromWebView && !windowChange) return

        val nowUp = SystemClock.uptimeMillis()
        if (nowUp < shieldQuietUntil || overlay.isShowing) return
        val urgent = windowChange || type == AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED
        val last = lastShieldScanAt[pkg] ?: 0L
        if (!urgent && nowUp - last < SHIELD_SCAN_MS) return
        if (!urgent && shieldJob?.isActive == true) return
        lastShieldScanAt[pkg] = nowUp

        // Copy what we need now: the event object is recycled as soon as this callback returns.
        val texts = ArrayList<String>(4)
        event.text?.forEach { it?.let { t -> texts.add(t.toString()) } }
        event.contentDescription?.let { texts.add(it.toString()) }
        val matcher = shield

        shieldJob?.cancel()
        shieldJob = scope.launch(shieldDispatcher) {
            scanWindow(pkg, isBrowser, texts, shieldBudget)
            if (texts.any { matcher.match(it) != null }) {
                withContext(Dispatchers.Main.immediate) { triggerShield() }
            }
        }
    }

    /** Collects the address bar (browsers) and web-view titles of the active window. Background thread. */
    private suspend fun scanWindow(pkg: String, isBrowser: Boolean, out: MutableList<String>, budget: FrameBudget) {
        val root = rootInActiveWindow ?: return
        try {
            if (root.packageName?.toString() != pkg) return
            if (isBrowser) {
                for (id in SurfaceIds.urlBarIds(pkg)) {
                    root.findAccessibilityNodeInfosByViewId(id)?.forEach { node ->
                        node.text?.let { out.add(it.toString()) }
                        node.recycleCompat()
                    }
                }
            }
            collectWebViewTitles(root, out, budget)
        } finally {
            root.recycleCompat()
        }
    }

    /**
     * Bounded breadth-first scan for WebView nodes; their text is usually the page title or URL.
     * Every child obtained here is recycled exactly once (the caller owns [root]).
     */
    private suspend fun collectWebViewTitles(root: AccessibilityNodeInfo, out: MutableList<String>, budget: FrameBudget) {
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var visited = 0
        try {
            while (queue.isNotEmpty() && visited < MAX_NODES) {
                val node = queue.poll() ?: break
                visited++
                try {
                    val cls = node.className?.toString().orEmpty()
                    if (cls.contains("WebView")) {
                        node.text?.let { out.add(it.toString()) }
                        node.contentDescription?.let { out.add(it.toString()) }
                    } else {
                        budget.await()
                        val n = node.childCount
                        for (i in 0 until n) {
                            budget.await()
                            node.getChild(i)?.let(queue::add)
                        }
                    }
                } finally {
                    if (node !== root) node.recycleCompat()
                }
            }
        } finally {
            // Nodes left over when the scan hit its bound.
            while (queue.isNotEmpty()) queue.poll()?.let { if (it !== root) it.recycleCompat() }
        }
    }

    private fun triggerShield() {
        if (SystemClock.uptimeMillis() < shieldQuietUntil || overlay.isShowing) return
        shieldQuietUntil = SystemClock.uptimeMillis() + SHIELD_QUIET_MS
        performGlobalAction(GLOBAL_ACTION_BACK)
        overlay.showShield(if (settings.shieldStrict) STRICT_SECONDS else 0)
    }

    /** Momentary system windows that never mean you left the app (screenshots, keyboards, the shade). */
    private fun isTransientPackage(pkg: String): Boolean =
        pkg == "com.android.systemui" || pkg.contains("inputmethod") || pkg.contains("keyboard") ||
            pkg.contains("screenshot") || pkg.contains("screenrecord")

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
            clearPending()
            // Reels counted in the last moment, not yet written.
            val unwritten = generateSequence { reelWrites.tryReceive().getOrNull() }.toList()
            if (unwritten.isNotEmpty()) CoroutineScope(Dispatchers.IO).launch { container.usage.recordReels(unwritten) }
            saveSwipeMemoryNow()
            val now = System.currentTimeMillis()
            listOfNotNull(watchTracker.update(null, now), longTracker.update(null, now)).forEach { seg ->
                CoroutineScope(Dispatchers.IO).launch { container.usage.recordWatch(seg) }
            }
        }
        handler.removeCallbacksAndMessages(null)
        if (::overlay.isInitialized) overlay.dismiss()
        runCatching { unregisterReceiver(systemReceiver) }
        tickerJob?.cancel()
        tickerGate.reset()
        shieldJob?.cancel()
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
        const val MAX_CARD_NODES = 40
        const val MAX_VIDEO_SEARCH_NODES = 140
        const val MAX_PARENT_DEPTH = 8
        /** Node fetches per display frame while reading a card or scanning for the Shield. */
        const val NODES_PER_FRAME = 35
        const val MAX_SIBLINGS = 8
        const val MAX_VIDEO_PROBE_NODES = 12
        /** A position-less swipe is over once its scroll events stop for this long. */
        const val INDEXLESS_QUIET_MS = 450L
        /** A position-less swipe settles at most this long after its first event, quiet or not. */
        const val INDEXLESS_MAX_WAIT_MS = 1_200L
        /** Looks at the moving pages this many times, this far apart, to tell a swipe's direction. */
        const val DIRECTION_SAMPLES = 4
        const val DIRECTION_SAMPLE_GAP_MS = 40L
        /** Pages must move at least this far between two looks to count as moving. */
        const val MIN_PAGE_MOTION_PX = 6
        const val MAX_LONG_VIDEO_PROBE = 90
        const val MAX_PLAYER_NODES = 160
        const val RECHECK_FIRST_MS = 300L
        const val RECHECK_LAST_MS = 700L
        const val WRITE_BATCH_MS = 250L
        const val WIDGET_MIN_MS = 3_000L
        const val SAVE_DELAY_MS = 1_500L
        /** Windows that open over an app without leaving it. */
        val SYSTEM_SHEETS = setOf(
            "android", "com.android.intentresolver", "com.android.permissioncontroller",
            "com.google.android.permissioncontroller", "com.google.android.gms", "com.android.chooser",
            "com.samsung.android.app.sharelive", "com.miui.securitycenter",
        )
        /** UI labels that appear on every reel, so they can't identify one. */
        val GENERIC_LABELS = setOf(
            "follow", "following", "subscribe", "subscribed", "like", "dislike", "share", "comment",
            "comments", "remix", "more", "more options", "send", "save", "sound", "original audio",
            "reels", "shorts", "pause", "play", "mute", "unmute",
        )
        const val STRICT_SECONDS = 30
    }
}

/** Returns nodes to the system pool on Android 12L and older (a no-op from Android 13). */
internal fun AccessibilityNodeInfo.recycleCompat() {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
        @Suppress("DEPRECATION")
        recycle()
    }
}

/** True if any node matches; every node in the list is recycled exactly once either way. */
internal inline fun List<AccessibilityNodeInfo>?.anyThenRecycle(predicate: (AccessibilityNodeInfo) -> Boolean): Boolean {
    if (this == null) return false
    var hit = false
    for (node in this) {
        if (!hit && predicate(node)) hit = true
        node.recycleCompat()
    }
    return hit
}
