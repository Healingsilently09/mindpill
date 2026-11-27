package com.mindpill.app.domain

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

data class ReelEvent(val timestamp: Long, val platform: Platform)

/** Quick-browse short-form feeds (Reels, Shorts) versus deep-dive long-form video (regular YouTube). */
enum class WatchKind { SHORT_FORM, LONG_FORM }

data class WatchSegment(
    val start: Long,
    val durationMs: Long,
    val platform: Platform,
    val kind: WatchKind = WatchKind.SHORT_FORM,
)

/** Per-day summary used by challenges. [hourly] has 24 buckets. */
data class DaySummary(val total: Int, val hourly: IntArray = IntArray(24)) {
    fun countBeforeHour(hour: Int): Int = hourly.take(hour.coerceIn(0, 24)).sum()
    fun countFromHour(hour: Int): Int = hourly.drop(hour.coerceIn(0, 24)).sum()

    override fun equals(other: Any?): Boolean =
        other is DaySummary && other.total == total && other.hourly.contentEquals(hourly)

    override fun hashCode(): Int = 31 * total + hourly.contentHashCode()

    companion object {
        val Empty = DaySummary(0)
    }
}

object StatsAggregator {

    fun dayOf(timestamp: Long, zone: ZoneId): LocalDate =
        Instant.ofEpochMilli(timestamp).atZone(zone).toLocalDate()

    fun hourOf(timestamp: Long, zone: ZoneId): Int =
        Instant.ofEpochMilli(timestamp).atZone(zone).hour

    fun hourly(events: List<ReelEvent>, zone: ZoneId): IntArray {
        val buckets = IntArray(24)
        events.forEach { buckets[hourOf(it.timestamp, zone)]++ }
        return buckets
    }

    fun byPlatform(events: List<ReelEvent>): Map<Platform, Int> =
        Platform.entries.associateWith { p -> events.count { it.platform == p } }

    fun watchByPlatform(segments: List<WatchSegment>): Map<Platform, Long> =
        Platform.entries.associateWith { p -> segments.filter { it.platform == p }.sumOf { it.durationMs } }

    /** Daily totals for each day from [from] to [to] inclusive. */
    fun dailyTotals(events: List<ReelEvent>, from: LocalDate, to: LocalDate, zone: ZoneId): List<Int> {
        val grouped = events.groupingBy { dayOf(it.timestamp, zone) }.eachCount()
        return generateSequence(from) { it.plusDays(1) }
            .takeWhile { !it.isAfter(to) }
            .map { grouped[it] ?: 0 }
            .toList()
    }

    fun summaries(events: List<ReelEvent>, zone: ZoneId): Map<LocalDate, DaySummary> =
        events.groupBy { dayOf(it.timestamp, zone) }.mapValues { (_, list) ->
            DaySummary(list.size, hourly(list, zone))
        }

    /** "1h 05m", "12m", "45s", "0m". */
    fun formatDuration(ms: Long): String {
        val totalSec = (ms / 1000).coerceAtLeast(0)
        val h = totalSec / 3600
        val m = (totalSec % 3600) / 60
        val s = totalSec % 60
        return when {
            h > 0 -> "${h}h ${m.toString().padStart(2, '0')}m"
            m > 0 -> "${m}m"
            s > 0 -> "${s}s"
            else -> "0m"
        }
    }
}
