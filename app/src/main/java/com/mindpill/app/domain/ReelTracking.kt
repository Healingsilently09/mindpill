package com.mindpill.app.domain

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
    private class Memory(cacheSize: Int) {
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
    fun reset() = memories.clear()

    /** The user left [platform] entirely (home, another app): its next visit starts fresh. */
    fun onAppExit(platform: Platform) {
        memories.remove(platform)
    }

    /** The feed went out of view inside the app (sheet, profile, search): memory is kept a while. */
    fun onSurfaceLeft(platform: Platform, now: Long) {
        memories[platform]?.let { if (it.leftAt == null) it.leftAt = now }
    }

    /**
     * Returns true when this scroll event settles on a reel not seen before.
     * [fingerprint] identifies the reel's content when it could be read (null otherwise).
     */
    fun onScroll(platform: Platform, fromIndex: Int, toIndex: Int, now: Long, fingerprint: String? = null): Boolean {
        val m = memoryFor(platform, now)
        val inFlight = fromIndex >= 0 && toIndex >= 0 && fromIndex != toIndex
        if (inFlight) return false

        val index = if (fromIndex >= 0) fromIndex else toIndex
        if (index < 0) return debounced(m, now, fallbackIntervalMs)

        val first = m.lastIndex == NO_INDEX
        val step = if (first) 0 else index - m.lastIndex
        if (!first && step == 0) return false // same reel, more events
        m.lastIndex = index

        val fp = fingerprint?.takeUnless { it in m.ambiguous }
        if (fp != null && fp == m.lastFingerprint && !first) {
            // The same text on two different reels can't identify either of them.
            m.ambiguous[fp] = Unit
            return stepCount(m, step, now)
        }
        m.lastFingerprint = fp ?: m.lastFingerprint
        if (first) {
            fp?.let { m.seen[it] = Unit }
            return false // the reel already on screen when tracking started
        }
        if (fp != null) {
            val rewatch = fp in m.seen
            m.seen[fp] = Unit
            return if (rewatch) {
                if (step > 0) m.behind = (m.behind - step).coerceAtLeast(0) else m.behind += -step
                false
            } else {
                m.behind = 0 // new content: we're at the front, wherever the index says
                debounced(m, now, minIntervalMs)
            }
        }
        return stepCount(m, step, now)
    }

    /** Position-only rule (no usable fingerprint). */
    private fun stepCount(m: Memory, step: Int, now: Long): Boolean = when {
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
            debounced(m, now, minIntervalMs) // at most one reel per settle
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

    private companion object {
        const val NO_INDEX = Int.MIN_VALUE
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
        return parts.joinToString("\u0001").lowercase()
    }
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
