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
    val dailyLimit: Int = 50,
    val cooldownEnabled: Boolean = false,
    val cooldown: CooldownRule = CooldownRule(maxReels = 10, perHours = 1),
    val schedules: List<Schedule> = emptyList(),
)

/** Decides whether Reels/Shorts are locked right now. Highest-priority lock wins. */
object BlockEngine {

    fun evaluate(
        config: BlockConfig,
        now: ZonedDateTime,
        todayCount: Int,
        recentReelTimes: List<Long> = emptyList(),
    ): BlockDecision {
        val local = now.toLocalDateTime()

        if (config.manualLock) {
            return BlockDecision(true, BlockReason.MANUAL, detail = "You switched the lock on")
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

        if (config.atLimitEnabled && todayCount >= config.dailyLimit) {
            return BlockDecision(
                blocked = true,
                reason = BlockReason.LIMIT,
                until = local.toLocalDate().plusDays(1).atStartOfDay(),
                detail = "$todayCount of ${config.dailyLimit} reels used today",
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
