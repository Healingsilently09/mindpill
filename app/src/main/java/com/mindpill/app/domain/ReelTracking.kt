package com.mindpill.app.domain

/**
 * Turns noisy accessibility scroll events from a Reels/Shorts pager into one count per *new* reel.
 *
 * Pagers report the visible item range on every scroll event. While a swipe is in flight the
 * range spans two items (from != to); once it settles both indices point at the same item.
 *
 * Rewatches never count. Each platform keeps its own memory:
 *  - the highest settled index in the current feed: only moving past it counts, so scrolling back
 *    to an earlier reel and forward again (5 -> 6 -> 5 -> 6) adds nothing;
 *  - a bounded cache of recently visited reels (index -> content fingerprint such as creator and
 *    caption). A different fingerprint at a known index reveals a refreshed feed (new feed,
 *    indices start over) and a fingerprint seen in an earlier feed is a rewatch, not a new reel.
 *    A fingerprint that shows up at two positions of one feed can't identify content (static
 *    labels like "Follow"), so it is ignored from then on.
 * Memory survives brief interruptions (comment and share sheets, a quick app switch) and expires
 * only after [sessionGapMs] away from the feed. When the app reports no indices at all we fall
 * back to a time-based debounce.
 */
class SwipeCounter(
    private val minIntervalMs: Long = 350,
    private val fallbackIntervalMs: Long = 900,
    private val sessionGapMs: Long = 5 * 60_000L,
    private val cacheSize: Int = 256,
) {
    private class Memory(cacheSize: Int) {
        // Current feed
        var feed = 0
        var lastSettled = NO_INDEX
        var highest = NO_INDEX
        val indexFingerprints = BoundedMap<Int, String>(cacheSize)
        val fingerprintIndex = BoundedMap<String, Int>(cacheSize)
        // Across feeds (until the session expires)
        val seenInFeed = BoundedMap<String, Int>(cacheSize)
        val ambiguous = BoundedMap<String, Unit>(cacheSize)
        var lastCountAt: Long? = null
        var leftAt: Long? = null

        fun newFeed() {
            feed++
            lastSettled = NO_INDEX
            highest = NO_INDEX
            indexFingerprints.clear()
            fingerprintIndex.clear()
        }
    }

    private val memories = HashMap<Platform, Memory>()

    /** Forgets everything (all platforms). */
    fun reset() = memories.clear()

    /** The user left [platform]'s feed (sheet, other screen, other app). Memory is kept for a while. */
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

        val fp = fingerprint?.takeUnless { it in m.ambiguous }
        if (fp != null) {
            val elsewhere = m.fingerprintIndex[fp]
            if (elsewhere != null && elsewhere != index) {
                // Same "fingerprint" at two positions of one feed: it isn't identifying the reel.
                m.ambiguous[fp] = Unit
                return settle(m, index, null, now)
            }
            val known = m.indexFingerprints[index]
            if (known != null && known != fp && known !in m.ambiguous) m.newFeed() // feed refreshed
        }
        return settle(m, index, fp, now)
    }

    private fun settle(m: Memory, index: Int, fp: String?, now: Long): Boolean {
        val rewatch = fp != null && m.seenInFeed[fp]?.let { it != m.feed } == true
        val first = m.lastSettled == NO_INDEX
        m.lastSettled = index
        if (fp != null) {
            m.indexFingerprints[index] = fp
            m.fingerprintIndex[fp] = index
            if (m.seenInFeed[fp] == null) m.seenInFeed[fp] = m.feed
        }
        if (first) {
            m.highest = index // the reel already on screen when tracking started
            return false
        }
        if (index <= m.highest) return false // scrolled back: a rewatch
        m.highest = index
        if (rewatch) return false // came back in a refreshed feed
        return debounced(m, now, minIntervalMs)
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
