package com.mindpill.app.domain

import java.time.Instant
import java.time.LocalDateTime
import java.time.ZonedDateTime

/** "X reels every Y hours" — a rolling window allowance. */
data class CooldownRule(val maxReels: Int, val perHours: Int) {
    val windowMillis: Long get() = perHours * 3_600_000L

    /**
     * Returns the epoch-millis at which watching is allowed again, or null if not cooling down.
     * Blocked once [maxReels] reels were counted within the last [perHours] hours.
     */
    fun blockedUntil(reelTimes: List<Long>, nowMillis: Long): Long? {
        if (maxReels <= 0 || perHours <= 0) return null
        val windowStart = nowMillis - windowMillis
        val recent = reelTimes.filter { it in (windowStart + 1)..nowMillis }.sorted()
        if (recent.size < maxReels) return null
        // Allowed again once enough of the oldest reels slide out of the window.
        return recent[recent.size - maxReels] + windowMillis
    }
}

enum class BlockReason(val title: String) {
    MANUAL("Reels Lock"),
    STUDY("Study Mode"),
    NIGHT("Night Lock"),
    SCHEDULE("Focus Schedule"),
    LIMIT("Daily Limit"),
    COOLDOWN("Cooldown"),
    LONG_VIDEO("Deep-dive Limit"),
}

data class BlockDecision(
    val blocked: Boolean,
    val reason: BlockReason? = null,
    val until: LocalDateTime? = null,
    val detail: String? = null,
) {
    companion object {
        val Open = BlockDecision(blocked = false)
    }
}

data class BlockConfig(
    val manualLock: Boolean = false,
    val nightLockEnabled: Boolean = false,
    val nightWindow: TimeWindow = TimeWindow(23 * 60, 7 * 60),
    val atLimitEnabled: Boolean = true,
    /** Independent daily limits: Instagram Reels and YouTube Shorts never share a budget. */
    val instagramLimit: Int = 50,
    val youtubeLimit: Int = 50,
    val cooldownEnabled: Boolean = false,
    val cooldown: CooldownRule = CooldownRule(maxReels = 10, perHours = 1),
    val schedules: List<Schedule> = emptyList(),
    /** End of a running Study Mode session (epoch ms): both feeds stay locked until then. */
    val studyUntil: Long? = null,
) {
    fun limitFor(platform: Platform): Int = when (platform) {
        Platform.INSTAGRAM -> instagramLimit
        Platform.YOUTUBE -> youtubeLimit
    }
}

/**
 * Decides whether one platform's short-video feed is locked right now. Highest-priority lock wins.
 * Locks you switch on (manual, Night Lock, schedules, cooldown) cover both feeds; the daily limit
 * is per platform, so reaching your Instagram limit never blocks YouTube Shorts and vice versa.
 */
object BlockEngine {

    fun evaluate(
        config: BlockConfig,
        now: ZonedDateTime,
        platform: Platform,
        todayCount: Int,
        recentReelTimes: List<Long> = emptyList(),
    ): BlockDecision {
        val local = now.toLocalDateTime()

        if (config.manualLock) {
            return BlockDecision(true, BlockReason.MANUAL, detail = "You switched the lock on")
        }

        config.studyUntil?.let { until ->
            if (now.toInstant().toEpochMilli() < until) {
                return BlockDecision(
                    blocked = true,
                    reason = BlockReason.STUDY,
                    until = LocalDateTime.ofInstant(Instant.ofEpochMilli(until), now.zone),
                    detail = "Study session in progress",
                )
            }
        }

        if (config.nightLockEnabled && config.nightWindow.contains(TimeWindow.minuteOf(local))) {
            return BlockDecision(
                blocked = true,
                reason = BlockReason.NIGHT,
                until = config.nightWindow.nextEnd(local),
                detail = "Curfew ${TimeWindow.formatMinute(config.nightWindow.startMinute)} – " +
                    TimeWindow.formatMinute(config.nightWindow.endMinute),
            )
        }

        config.schedules.firstOrNull { it.isActiveAt(local) }?.let { schedule ->
            return BlockDecision(
                blocked = true,
                reason = BlockReason.SCHEDULE,
                until = schedule.window.nextEnd(local),
                detail = schedule.name,
            )
        }

        val limit = config.limitFor(platform)
        if (config.atLimitEnabled && todayCount >= limit) {
            return BlockDecision(
                blocked = true,
                reason = BlockReason.LIMIT,
                until = local.toLocalDate().plusDays(1).atStartOfDay(),
                detail = "$todayCount of $limit ${platform.feedName} used today",
            )
        }

        if (config.cooldownEnabled) {
            val nowMillis = now.toInstant().toEpochMilli()
            config.cooldown.blockedUntil(recentReelTimes, nowMillis)?.let { untilMillis ->
                return BlockDecision(
                    blocked = true,
                    reason = BlockReason.COOLDOWN,
                    until = LocalDateTime.ofInstant(Instant.ofEpochMilli(untilMillis), now.zone),
                    detail = "${config.cooldown.maxReels} reels every ${config.cooldown.perHours}h",
                )
            }
        }

        return BlockDecision.Open
    }
}
