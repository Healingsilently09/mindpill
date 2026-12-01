package com.mindpill.app.domain

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.onEach

/**
 * Turns noisy accessibility scroll events from a Reels/Shorts pager into one count per *new* reel.
 *
 * Pagers report the visible item range on every scroll event. While a swipe is in flight the
 * range spans two items (from != to); once it settles both indices point at the same item.
 *
 * Counting works on *relative steps*, not absolute positions, because both apps recycle and trim
 * their feed lists: after a dozen reels the same positions come round again, so "only count above
 * the highest index" would freeze the count. Instead each platform tracks how many reels you are
 * [behind] the newest one you've reached:
 *  - one step back adds one to [behind]; one step forward first pays that back (a rewatch) and
 *    only counts once you are at the front again, so 5 -> 6 -> 5 -> 6 counts once;
 *  - a jump of several positions at once is the list being re-indexed (or events coalescing),
 *    never a reason to count more than one reel;
 *  - when the reel's content fingerprint (creator, caption) could be read, it is the final word:
 *    a fingerprint already seen is a rewatch, a new one is a new reel even at a reused position.
 *    A fingerprint repeating on consecutive different reels is a static label ("Follow"), so it is
 *    ignored from then on.
 * Memory survives comment/share sheets; it is cleared when you leave the app ([onAppExit]) and
 * after [sessionGapMs] away from the feed.
 */
class SwipeCounter(
    private val minIntervalMs: Long = 350,
    private val fallbackIntervalMs: Long = 900,
    private val sessionGapMs: Long = 5 * 60_000L,
    private val cacheSize: Int = 256,
) {
    private class Memory(val cacheSize: Int) {
        var lastIndex = NO_INDEX
        var behind = 0
        var lastFingerprint: String? = null
        val seen = BoundedMap<String, Unit>(cacheSize)
        val ambiguous = BoundedMap<String, Unit>(cacheSize)
        var lastCountAt: Long? = null
        var leftAt: Long? = null
    }

    private val memories = HashMap<Platform, Memory>()

    /** Forgets everything (all platforms). */
    fun reset() {
        memories.clear()
        dirty = true
    }

    /** The user left [platform] entirely (home, another app): its next visit starts fresh. */
    fun onAppExit(platform: Platform) {
        if (memories.remove(platform) != null) dirty = true
    }

    /** The feed went out of view inside the app (sheet, profile, search): memory is kept a while. */
    fun onSurfaceLeft(platform: Platform, now: Long) {
        memories[platform]?.let {
            if (it.leftAt == null) {
                it.leftAt = now
                dirty = true
            }
        }
    }

    /**
     * Returns true when this scroll event settles on a reel not seen before.
     * [fingerprint] identifies the reel's content when it could be read (null otherwise); it is
     * hashed straight away, so no caption text is kept. [countable] is false for cards that take a
     * place in the feed but are not reels you watched (ads): their position is tracked so the
     * steps around them stay right, but they never count.
     */
    fun onScroll(
        platform: Platform,
        fromIndex: Int,
        toIndex: Int,
        now: Long,
        fingerprint: String? = null,
        countable: Boolean = true,
    ): Boolean {
        val m = memoryFor(platform, now)
        dirty = true
        val inFlight = fromIndex >= 0 && toIndex >= 0 && fromIndex != toIndex
        if (inFlight) return false

        val index = if (fromIndex >= 0) fromIndex else toIndex
        if (index < 0) return debounced(m, now, fallbackIntervalMs)

        val first = m.lastIndex == NO_INDEX
        val step = if (first) 0 else index - m.lastIndex
        if (!first && step == 0) return false // same reel, more events
        m.lastIndex = index

        val fp = fingerprint?.let(::key)?.takeUnless { it in m.ambiguous }
        if (fp != null && fp == m.lastFingerprint && !first) {
            // The same text on two different reels can't identify either of them.
            m.ambiguous[fp] = Unit
            return stepCount(m, step, now, countable)
        }
        m.lastFingerprint = fp ?: m.lastFingerprint
        if (first) {
            fp?.let { m.seen[it] = Unit }
            return false // the reel already on screen when tracking started
        }
        if (fp != null) {
            val rewatch = fp in m.seen
            m.seen[fp] = Unit
            return when {
                rewatch -> {
                    if (step > 0) m.behind = (m.behind - step).coerceAtLeast(0) else m.behind += -step
                    false
                }
                // One step back is a back swipe: it never counts, even when the card's text wasn't
                // seen before (it may not have been readable the first time). A jump of several
                // positions back with text never seen is the list being re-indexed or refreshed
                // (a new reel at a reused position), which still counts.
                step == -1 -> {
                    m.behind += 1
                    false
                }
                else -> {
                    m.behind = 0 // new content: we're at the front, wherever the index says
                    countable && debounced(m, now, minIntervalMs)
                }
            }
        }
        return stepCount(m, step, now, countable)
    }

    /**
     * A swipe on a pager that reports no item positions (YouTube's current Shorts player sends
     * its scroll events from `reel_player_underlay` with -1/-1), called once the burst of events
     * from one swipe has gone quiet. Identity comes from the Short now on screen ([fingerprint]:
     * its channel and caption): a new one counts, one seen before (swiping back up) doesn't. An
     * identity that repeats on consecutive swipes is static text, not the Short's own: it is
     * marked ambiguous and never used again. [forward] is the swipe's direction when it could be
     * told (false = back up, null = unknown). A swipe that isn't known to go forward never counts
     * unless it shows a Short never seen before: back swipes, unreadable Shorts and repeats with
     * no direction all stay at the current count. Known-forward swipes without a usable identity
     * count by time (at most one per [fallbackIntervalMs]), so the count can't freeze either.
     */
    fun onIndexlessSwipe(
        platform: Platform,
        now: Long,
        fingerprint: String?,
        countable: Boolean = true,
        forward: Boolean? = null,
    ): Boolean {
        val m = memoryFor(platform, now)
        dirty = true
        val fp = fingerprint?.let(::key)?.takeUnless { it in m.ambiguous }
        if (forward == false) {
            // A swipe back up (the scroll went the other way): never a new Short. Remember what's
            // on screen so swiping forward again to it is a rewatch too.
            m.lastFingerprint = fp
            fp?.let { m.seen[it] = Unit }
            return false
        }
        if (fp == null) {
            // Nothing usable to identify this Short: whatever was last on screen is gone. Without
            // an identity only a swipe known to go forward counts; an unknown direction may be a
            // swipe back (59 -> 60 -> back must stay 60).
            m.lastFingerprint = null
            return forward == true && countable && debounced(m, now, fallbackIntervalMs)
        }
        if (fp == m.lastFingerprint) {
            // The same identity after a swipe: either a drag that snapped back to the same Short
            // (it even looks like a forward swipe while it moves), or static text (a label every
            // Short shows). Neither adds one. The text is marked ambiguous, so if it was static,
            // the next swipes count without it (by direction and time) and nothing freezes.
            m.ambiguous[fp] = Unit
            m.lastFingerprint = null
            return false
        }
        m.lastFingerprint = fp
        val rewatch = fp in m.seen
        m.seen[fp] = Unit
        return !rewatch && countable && debounced(m, now, minIntervalMs)
    }

    /** Position-only rule (no usable fingerprint). */
    private fun stepCount(m: Memory, step: Int, now: Long, countable: Boolean): Boolean = when {
        step == -1 -> {
            m.behind++
            false
        }
        step < -1 -> {
            // Several positions back at once: the list was re-indexed (items trimmed from the
            // front), not several back-swipes. Re-anchor here without counting.
            m.behind = 0
            false
        }
        m.behind >= step -> {
            m.behind -= step // stepping forward through reels already watched
            false
        }
        else -> {
            m.behind = 0
            countable && debounced(m, now, minIntervalMs) // at most one reel per settle
        }
    }

    private fun debounced(m: Memory, now: Long, interval: Long): Boolean {
        val last = m.lastCountAt
        if (last != null && now - last < interval) return false
        m.lastCountAt = now
        return true
    }

    private fun memoryFor(platform: Platform, now: Long): Memory {
        val existing = memories[platform]
        val left = existing?.leftAt
        if (existing != null && left != null && now - left > sessionGapMs) {
            return Memory(cacheSize).also { memories[platform] = it }
        }
        existing?.leftAt = null
        return existing ?: Memory(cacheSize).also { memories[platform] = it }
    }

    // ---- Persistence ------------------------------------------------------------------------

    /** True when memory changed since the last [snapshot] (the caller decides when to save). */
    var dirty: Boolean = false
        private set

    /**
     * The per-platform memory as plain text, so a restarted service (process death, reboot,
     * accessibility re-enabled) picks up exactly where it left off. Fingerprints are hashes.
     */
    fun snapshot(now: Long): String {
        dirty = false
        return memories.entries.joinToString("\n") { (platform, m) ->
            listOf(
                platform.name, m.lastIndex.toString(), m.behind.toString(),
                (m.leftAt ?: now).toString(), m.lastFingerprint.orEmpty(),
                m.seen.keys.joinToString(LIST), m.ambiguous.keys.joinToString(LIST),
            ).joinToString(FIELD)
        }
    }

    /**
     * Restores a [snapshot]. Each platform's memory counts as "left" at the time it was saved, so
     * the usual [sessionGapMs] rule decides whether it still applies. Bad input is ignored.
     */
    fun restore(snapshot: String, now: Long) {
        snapshot.lineSequence().filter { it.isNotBlank() }.forEach { line ->
            runCatching {
                val f = line.split(FIELD)
                val platform = Platform.valueOf(f[0])
                val leftAt = f[3].toLong()
                if (now - leftAt > sessionGapMs || memories.containsKey(platform)) return@runCatching
                val m = Memory(cacheSize)
                m.lastIndex = f[1].toInt()
                m.behind = f[2].toInt().coerceAtLeast(0)
                m.leftAt = leftAt
                m.lastFingerprint = f[4].ifEmpty { null }
                f[5].split(LIST).filter { it.isNotEmpty() }.forEach { m.seen[it] = Unit }
                f[6].split(LIST).filter { it.isNotEmpty() }.forEach { m.ambiguous[it] = Unit }
                memories[platform] = m
            }
        }
    }

    private companion object {
        const val NO_INDEX = Int.MIN_VALUE
        const val FIELD = "\u0002"
        const val LIST = "\u0003"

        /** A short, one-way key for a fingerprint: memory (and the saved file) never hold captions. */
        fun key(fingerprint: String): String {
            val digest = java.security.MessageDigest.getInstance("SHA-256").digest(fingerprint.toByteArray())
            return digest.take(8).joinToString("") { "%02x".format(it) }
        }
    }
}

/** A small LRU map: the oldest entries fall out once [maxSize] is reached. */
internal class BoundedMap<K, V>(private val maxSize: Int) : LinkedHashMap<K, V>(16, 0.75f, true) {
    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, V>?): Boolean = size > maxSize
}

/**
 * Builds a stable content fingerprint for a reel from the texts on its card (creator handle,
 * caption, audio name). Counters such as "1.2K" or "34 comments" change while you watch, so
 * purely numeric or count-like texts are ignored. Null when nothing usable was found.
 */
object ReelFingerprint {
    private val countLike = Regex("""^[\d.,\s]+[KkMmBb]?(\s+\S+)?$""")

    fun of(texts: List<String>): String? {
        val parts = texts.asSequence()
            .map { it.trim() }
            .filter { it.length >= 3 && !countLike.matches(it) }
            .distinct()
            .take(3)
            .toList()
        if (parts.isEmpty()) return null
        return parts.joinToString("\u0001") { it.replace(whitespace, " ") }.lowercase()
    }

    private val whitespace = Regex("""\s+""")

    /**
     * Identity of the Short / Reel on screen from the visible texts of the whole player (not one
     * card): its channel handle ("@name") and its caption (the longest real text). Toolbar and
     * button labels are short and the same on every Short, so they never decide it on their own.
     * Null when neither is found.
     */
    fun ofPlayer(texts: List<String>): String? {
        val clean = texts.map { it.trim() }.filter { it.isNotEmpty() && !countLike.matches(it) }
        val handle = clean.firstOrNull { it.startsWith("@") && it.length in 3..60 && ' ' !in it }
        val caption = clean.filter { !it.startsWith("@") && it.length >= 12 }.maxByOrNull { it.length }
        if (handle == null && caption == null) return null
        return listOfNotNull(handle, caption).joinToString("\u0001") { it.replace(whitespace, " ") }.lowercase()
    }
}

/**
 * Tells a reel you watched apart from cards that only occupy a place in the feed. Ads in Reels and
 * Shorts carry a "Sponsored" / "Ad" label or an advertiser call to action; such cards are tracked
 * for position but never counted. Creator content with a "Paid partnership" or "Paid promotion"
 * disclosure is still a reel and still counts.
 */
object ReelCardClassifier {
    private val adLabels = setOf("sponsored", "ad", "ads", "promoted", "visit advertiser", "visit site")
    private val adPrefixes = listOf("sponsored ·", "sponsored•", "sponsored -", "ad ·", "ad•", "ad -", "ad · ")

    fun isAd(texts: List<String>): Boolean = texts.any { raw ->
        val t = raw.trim().lowercase()
        t in adLabels || adPrefixes.any { t.startsWith(it) }
    }

    private val videoClasses = listOf("TextureView", "SurfaceView", "VideoView", "PlayerView", "ExoPlayer")
    // "clips_media" is gone: Instagram uses that media container for photo posts too, which made
    // photo posts in the Reels feed count as videos.
    private val videoIds = listOf("video", "player", "reel_watch")

    /** A view that actually renders video frames (TextureView, SurfaceView, a player view). */
    fun isVideoClass(className: String?): Boolean {
        val cls = className.orEmpty()
        return videoClasses.any { cls.contains(it) }
    }

    /** A node that renders video (the player surface of a reel or short), by class or by id. */
    fun isVideoSurface(className: String?, viewId: String?): Boolean {
        if (isVideoClass(className)) return true
        val id = viewId?.substringAfter(":id/")?.lowercase() ?: return false
        return videoIds.any { id.contains(it) }
    }

    /**
     * True when a scrolled list looks like the full-screen Reels/Shorts pager rather than a
     * comment sheet, share row, profile grid or home feed: it must fill most of the screen.
     */
    fun isFullScreenPager(width: Int, height: Int, screenWidth: Int, screenHeight: Int): Boolean =
        screenWidth > 0 && screenHeight > 0 && width >= screenWidth * 0.9f && height >= screenHeight * 0.7f
}

/**
 * Measures time spent on a surface, emitting segments as the user leaves or on flush.
 * One tracker per [kind]: short-form feeds and long-form videos are timed independently.
 */
class WatchTimeTracker(
    private val maxSegmentMs: Long = 15 * 60_000L,
    private val kind: WatchKind = WatchKind.SHORT_FORM,
) {
    var activePlatform: Platform? = null
        private set
    private var since: Long = 0L

    /** Report the surface currently on screen (null when none). Returns a finished segment, if any. */
    fun update(current: Platform?, now: Long): WatchSegment? {
        if (current == activePlatform) return null
        val finished = segmentUntil(now)
        activePlatform = current
        since = now
        return finished
    }

    /** Close the running segment at [now] and immediately start a new one on the same surface. */
    fun flush(now: Long): WatchSegment? {
        val seg = segmentUntil(now)
        since = now
        return seg
    }

    /** Time in the still-open segment (not yet emitted), for live limit checks. */
    fun openDurationMs(now: Long): Long =
        if (activePlatform == null) 0 else (now - since).coerceIn(0, maxSegmentMs)

    private fun segmentUntil(now: Long): WatchSegment? {
        val p = activePlatform ?: return null
        val duration = (now - since).coerceIn(0, maxSegmentMs)
        return if (duration > 0) WatchSegment(since, duration, p, kind) else null
    }
}

/**
 * Decides whether a settled card counts as a video reel. Photo posts mixed into a feed have no
 * player surface, so they are skipped. But player surfaces aren't always visible to accessibility
 * (it differs between app versions), so a missing player only means "not a video" once this app
 * has recently shown players on most of its cards; otherwise every card counts.
 *
 * A reel's player is often attached a few hundred milliseconds *after* the swipe settles. Judging
 * on that first look alone made a run of 2-3 real reels look like photos (the count froze), and
 * those misses then dragged the history below [minShare] so counting resumed (the count "jumped"
 * on, without the missed reels). So a card with no player yet gets [Verdict.RECHECK] and is looked
 * at again; only the final answer is recorded, and a card you swipe past before it could be
 * checked again counts ([superseded]) rather than ever freezing the count.
 */
class VideoGate(private val window: Int = 12, private val minShare: Float = 0.5f, private val minSamples: Int = 4) {
    enum class Verdict { VIDEO, NOT_VIDEO, RECHECK }

    private val recent = HashMap<Platform, ArrayDeque<Boolean>>()

    /** Whether a missing player can be trusted to mean "photo" on [platform] right now. */
    fun trusted(platform: Platform): Boolean {
        val history = recent[platform] ?: return false
        return history.size >= minSamples && history.count { it } >= history.size * minShare
    }

    /** The first look at a settled card. */
    fun firstLook(platform: Platform, hasVideoSurface: Boolean): Verdict = when {
        hasVideoSurface -> record(platform, true).let { Verdict.VIDEO }
        // Players aren't reliably visible in this app: count, as before, and remember it.
        !trusted(platform) -> record(platform, false).let { Verdict.VIDEO }
        else -> Verdict.RECHECK
    }

    /** A later look at the same card; [last] = no more looks after this one. */
    fun recheck(platform: Platform, hasVideoSurface: Boolean, last: Boolean): Verdict = when {
        hasVideoSurface -> record(platform, true).let { Verdict.VIDEO }
        last -> record(platform, false).let { Verdict.NOT_VIDEO }
        else -> Verdict.RECHECK
    }

    /** You moved on before the card could be looked at again: it counts, and teaches nothing. */
    fun superseded(@Suppress("UNUSED_PARAMETER") platform: Platform): Verdict = Verdict.VIDEO

    private fun record(platform: Platform, hasVideo: Boolean) {
        val history = recent.getOrPut(platform) { ArrayDeque() }
        history.addLast(hasVideo)
        while (history.size > window) history.removeFirst()
    }
}

/**
 * Caps how many accessibility nodes MindPill fetches per display frame. Every getChild() /
 * getChildCount() is a round trip served by the *watched app's* UI thread (Instagram, YouTube),
 * so a burst of a hundred fetches right as a swipe settles stole frames from their own scrolling.
 * With at most [perFrame] fetches per [frameMs] window, a card is read over a few frames instead.
 */
class FrameBudget(
    private val perFrame: Int = 35,
    private val frameMs: Long = 16L,
    private val clock: () -> Long,
) {
    private var windowStart = Long.MIN_VALUE
    private var used = 0

    /** Suspends until a fetch fits in the current frame's budget, then takes it. */
    suspend fun await() {
        while (true) {
            val wait = take()
            if (wait == 0L) return
            kotlinx.coroutines.delay(wait)
        }
    }

    /** Takes one fetch from this frame's budget; 0 if allowed now, else the ms to wait for the next frame. */
    fun take(): Long {
        val now = clock()
        if (windowStart == Long.MIN_VALUE || now - windowStart >= frameMs) {
            windowStart = now
            used = 0
        }
        if (used < perFrame) {
            used++
            return 0L
        }
        return (windowStart + frameMs - now).coerceAtLeast(1L)
    }
}

/**
 * Today's per-platform counts as the floating pill shows them: raised the instant a reel counts,
 * then kept in step with the database (whose batched, encrypted writes land a moment later).
 * The shown value is the larger of the two and never goes down within a day, so the pill neither
 * waits on SQLCipher nor flickers or skips numbers as writes and re-queries interleave.
 */
class LiveCounts {
    private data class Key(val epochDay: Long, val platform: Platform)

    private val live = MutableStateFlow<Map<Key, Int>>(emptyMap())
    private val fromDb = HashMap<Key, Int>()

    /** A reel on [platform] just counted (day [epochDay]). Returns the new live count. */
    @Synchronized
    fun counted(epochDay: Long, platform: Platform): Int {
        val k = Key(epochDay, platform)
        val next = maxOf(live.value[k] ?: 0, fromDb[k] ?: 0) + 1
        live.value = live.value + (k to next)
        return next
    }

    /** The database's count for that day (a query or a Room emission). */
    @Synchronized
    fun sawDb(epochDay: Long, platform: Platform, count: Int) {
        val k = Key(epochDay, platform)
        fromDb[k] = maxOf(fromDb[k] ?: 0, count)
        if ((live.value[k] ?: 0) < count) live.value = live.value + (k to count)
    }

    /** The count to show / enforce: never below the database's, never below what already counted. */
    @Synchronized
    fun current(epochDay: Long, platform: Platform): Int {
        val k = Key(epochDay, platform)
        return maxOf(live.value[k] ?: 0, fromDb[k] ?: 0)
    }

    /** [db] (Room's live count) merged with the instant counts, as one distinct, monotonic flow. */
    fun observe(epochDay: Long, platform: Platform, db: Flow<Int>): Flow<Int> {
        val k = Key(epochDay, platform)
        return combine(db.onEach { sawDb(epochDay, platform, it) }, live) { d, l -> maxOf(d, l[k] ?: 0) }
            .distinctUntilChanged()
    }
}
