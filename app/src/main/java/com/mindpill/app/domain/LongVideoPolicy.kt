package com.mindpill.app.domain

import java.time.ZonedDateTime

/**
 * Deep-dive limit for long-form video (regular YouTube videos, not Shorts). Independent of the
 * quick-browse Reels/Shorts count: it caps minutes of long-video watch time per day.
 */
object LongVideoPolicy {

    fun limitMs(limitMinutes: Int): Long = limitMinutes.coerceAtLeast(0) * 60_000L

    fun remainingMs(limitMinutes: Int, watchedMs: Long): Long = (limitMs(limitMinutes) - watchedMs).coerceAtLeast(0)

    fun fraction(limitMinutes: Int, watchedMs: Long): Float {
        val limit = limitMs(limitMinutes)
        return if (limit <= 0) 1f else (watchedMs.toFloat() / limit).coerceAtLeast(0f)
    }

    /** Blocked once today's long-video time reaches the limit; unlocks at midnight. */
    fun evaluate(enabled: Boolean, limitMinutes: Int, watchedTodayMs: Long, now: ZonedDateTime): BlockDecision {
        if (!enabled || watchedTodayMs < limitMs(limitMinutes)) return BlockDecision.Open
        return BlockDecision(
            blocked = true,
            reason = BlockReason.LONG_VIDEO,
            until = now.toLocalDate().plusDays(1).atStartOfDay(),
            detail = "${StatsAggregator.formatDuration(watchedTodayMs)} of ${limitMinutes}m long videos today",
        )
    }
}

/** Tells YouTube's full watch-page player apart from the miniplayer and small inline previews. */
object LongVideoDetector {
    /** Minimum share of the screen width the player must fill to count as watching. */
    const val MIN_WIDTH_FRACTION = 0.6f

    fun isExpandedPlayer(playerWidthPx: Int, screenWidthPx: Int): Boolean =
        screenWidthPx > 0 && playerWidthPx >= screenWidthPx * MIN_WIDTH_FRACTION
}
