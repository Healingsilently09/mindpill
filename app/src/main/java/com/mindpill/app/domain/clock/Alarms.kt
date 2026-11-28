package com.mindpill.app.domain.clock

import java.time.DayOfWeek
import java.time.Duration
import java.time.Instant
import java.time.LocalTime
import java.time.ZonedDateTime

/** How an alarm must be dismissed once it rings. */
enum class DismissChallenge(val label: String) {
    SLIDE("Slide"),
    SCRAMBLE("Scramble"),
    MATH("Math"),
}

/** Optional hands-free action while ringing, detected only while an alarm is actually ringing. */
enum class AlarmGesture(val label: String, val snoozes: Boolean) {
    NONE("Off", false),
    FLIP_SNOOZE("Flip to snooze", true),
    FLIP_DISMISS("Flip to dismiss", false),
    SHAKE_SNOOZE("Shake to snooze", true),
    SHAKE_DISMISS("Shake to dismiss", false),
}

/** The scheduling-relevant part of an alarm. Times are epoch millis. */
data class AlarmRule(
    val hour: Int,
    val minute: Int,
    val days: Set<DayOfWeek>,
    val enabled: Boolean = true,
    val snoozedUntil: Long? = null,
    val skipUntil: Long? = null,
)

object AlarmMath {
    val WEEKDAYS: Set<DayOfWeek> = setOf(DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY, DayOfWeek.FRIDAY)
    val WEEKENDS: Set<DayOfWeek> = setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY)
    val EVERY_DAY: Set<DayOfWeek> = DayOfWeek.entries.toSet()

    const val REMINDER_MINUTES = 15L

    /**
     * The first moment strictly after [after] when an alarm at [hour]:[minute] rings.
     * Empty [days] means "once" (the next occurrence of that time). Uses the zone of [after], so a
     * time that falls in a DST gap rings at the shifted wall time (e.g. 02:30 becomes 03:30).
     */
    fun nextTrigger(hour: Int, minute: Int, days: Set<DayOfWeek>, after: ZonedDateTime): ZonedDateTime {
        val time = LocalTime.of(hour, minute)
        for (offset in 0L..8L) {
            val date = after.toLocalDate().plusDays(offset)
            if (days.isNotEmpty() && date.dayOfWeek !in days) continue
            val candidate = ZonedDateTime.of(date, time, after.zone)
            if (candidate.isAfter(after)) return candidate
        }
        error("No trigger found for $hour:$minute on $days")
    }

    /** When this alarm will next ring, honouring snooze and a skipped occurrence; null if off. */
    fun nextRing(rule: AlarmRule, now: ZonedDateTime): ZonedDateTime? {
        if (!rule.enabled) return null
        val nowMs = now.toInstant().toEpochMilli()
        rule.snoozedUntil?.takeIf { it > nowMs }?.let { return Instant.ofEpochMilli(it).atZone(now.zone) }
        val from = rule.skipUntil?.takeIf { it > nowMs }?.let { Instant.ofEpochMilli(it).atZone(now.zone) } ?: now
        return nextTrigger(rule.hour, rule.minute, rule.days, from)
    }

    /** The optional advance reminder, 15 minutes before [ring], if that is still in the future. */
    fun reminderAt(ring: ZonedDateTime, now: ZonedDateTime): ZonedDateTime? =
        ring.minusMinutes(REMINDER_MINUTES).takeIf { it.isAfter(now) }

    /** Skipping an occurrence: scheduling resumes from just after it. */
    fun skipUntilAfter(ring: ZonedDateTime): Long = ring.plusMinutes(1).toInstant().toEpochMilli()

    fun describeRepeat(days: Set<DayOfWeek>): String = when {
        days.isEmpty() -> "Once"
        days == EVERY_DAY -> "Every day"
        days == WEEKDAYS -> "Weekdays"
        days == WEEKENDS -> "Weekends"
        else -> DayOfWeek.entries.filter { it in days }.joinToString(", ") { it.name.take(3).lowercase().replaceFirstChar(Char::titlecase) }
    }

    fun untilLabel(now: ZonedDateTime, ring: ZonedDateTime): String {
        val minutes = Duration.between(now, ring).toMinutes().coerceAtLeast(0)
        val d = minutes / (24 * 60)
        val h = (minutes / 60) % 24
        val m = minutes % 60
        return when {
            minutes < 1 -> "Rings in less than a minute"
            d > 0 -> "Rings in ${d}d ${h}h"
            h > 0 -> "Rings in ${h}h ${m}m"
            else -> "Rings in ${m}m"
        }
    }

    fun daysToMask(days: Set<DayOfWeek>): Int = days.fold(0) { acc, d -> acc or (1 shl (d.value - 1)) }
    fun maskToDays(mask: Int): Set<DayOfWeek> = DayOfWeek.entries.filter { mask and (1 shl (it.value - 1)) != 0 }.toSet()
}

/** Snooze rules: [minutes] per snooze, at most [maxSnoozes] times (0 = no snooze). */
data class SnoozePolicy(val minutes: Int, val maxSnoozes: Int) {
    fun canSnooze(used: Int): Boolean = minutes > 0 && maxSnoozes > 0 && used < maxSnoozes
    fun remaining(used: Int): Int = (maxSnoozes - used).coerceAtLeast(0)
    fun snoozeUntil(nowMs: Long): Long = nowMs + minutes * 60_000L
}

/** Gradual volume: starts soft and ramps to full over the ramp time; auto-silences after the ring duration. */
object VolumeRamp {
    const val START = 0.08f

    fun volumeAt(elapsedMs: Long, rampMs: Long, max: Float = 1f): Float {
        if (rampMs <= 0) return max
        val start = minOf(START, max)
        val t = (elapsedMs.toFloat() / rampMs).coerceIn(0f, 1f)
        return start + (max - start) * t
    }

    fun shouldAutoSilence(elapsedMs: Long, ringMinutes: Int): Boolean = ringMinutes > 0 && elapsedMs >= ringMinutes * 60_000L
}
