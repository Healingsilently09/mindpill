package com.mindpill.app.domain

/**
 * Turns noisy accessibility scroll events from a Reels/Shorts pager into one count per swipe.
 *
 * Pagers report the visible item range on every scroll event. While a swipe is in flight the
 * range spans two items (from != to); once it settles both indices point at the same item.
 * A swipe is counted when the settled item changes. When the app reports no indices at all we
 * fall back to a time-based debounce.
 */
class SwipeCounter(
    private val minIntervalMs: Long = 350,
    private val fallbackIntervalMs: Long = 900,
) {
    private var platform: Platform? = null
    private var settledIndex: Int = NO_INDEX
    private var lastCountAt: Long? = null

    fun reset() {
        platform = null
        settledIndex = NO_INDEX
        lastCountAt = null
    }

    /** Returns true when this scroll event completes a new reel swipe. */
    fun onScroll(platform: Platform, fromIndex: Int, toIndex: Int, now: Long): Boolean {
        if (platform != this.platform) {
            reset()
            this.platform = platform
        }
        val inFlight = fromIndex >= 0 && toIndex >= 0 && fromIndex != toIndex
        if (inFlight) return false

        val index = if (fromIndex >= 0) fromIndex else toIndex
        if (index >= 0) {
            if (settledIndex == NO_INDEX) {
                settledIndex = index // first sighting is the reel already on screen
                return false
            }
            if (index == settledIndex) return false
            settledIndex = index
            val last = lastCountAt
            if (last != null && now - last < minIntervalMs) return false
            lastCountAt = now
            return true
        }

        val last = lastCountAt
        if (last != null && now - last < fallbackIntervalMs) return false
        lastCountAt = now
        return true
    }

    private companion object {
        const val NO_INDEX = Int.MIN_VALUE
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
