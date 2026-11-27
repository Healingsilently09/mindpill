package com.mindpill.app.domain

import java.time.DayOfWeek
import java.time.LocalDateTime
import java.time.LocalTime

const val MINUTES_PER_DAY = 24 * 60

/**
 * A daily window between two minutes-of-day. [endMinute] is exclusive.
 * When end is before start the window wraps past midnight (e.g. 23:00 → 07:00).
 * Equal start and end means an empty window.
 */
data class TimeWindow(val startMinute: Int, val endMinute: Int) {
    init {
        require(startMinute in 0 until MINUTES_PER_DAY) { "startMinute out of range: $startMinute" }
        require(endMinute in 0 until MINUTES_PER_DAY) { "endMinute out of range: $endMinute" }
    }

    val isEmpty: Boolean get() = startMinute == endMinute
    val wrapsMidnight: Boolean get() = endMinute < startMinute

    val durationMinutes: Int
        get() = when {
            isEmpty -> 0
            wrapsMidnight -> MINUTES_PER_DAY - startMinute + endMinute
            else -> endMinute - startMinute
        }

    fun contains(minuteOfDay: Int): Boolean = when {
        isEmpty -> false
        wrapsMidnight -> minuteOfDay >= startMinute || minuteOfDay < endMinute
        else -> minuteOfDay in startMinute until endMinute
    }

    fun contains(time: LocalTime): Boolean = contains(time.hour * 60 + time.minute)

    /** The next moment at or after [now] when this window ends. */
    fun nextEnd(now: LocalDateTime): LocalDateTime {
        val endToday = now.toLocalDate().atTime(endMinute / 60, endMinute % 60)
        return if (endToday.isAfter(now)) endToday else endToday.plusDays(1)
    }

    companion object {
        fun of(startHour: Int, startMin: Int, endHour: Int, endMin: Int) =
            TimeWindow(startHour * 60 + startMin, endHour * 60 + endMin)

        fun minuteOf(dateTime: LocalDateTime) = dateTime.hour * 60 + dateTime.minute

        /** "11:00 PM" style label for a minute-of-day. */
        fun formatMinute(minuteOfDay: Int): String {
            val h = minuteOfDay / 60
            val m = minuteOfDay % 60
            val h12 = when (val x = h % 12) { 0 -> 12; else -> x }
            val ampm = if (h < 12) "AM" else "PM"
            return if (m == 0) "$h12 $ampm" else "$h12:${m.toString().padStart(2, '0')} $ampm"
        }
    }
}

/** A user-defined study/focus window that locks Reels & Shorts on chosen days. */
data class Schedule(
    val id: Long,
    val name: String,
    val window: TimeWindow,
    val days: Set<DayOfWeek> = DayOfWeek.entries.toSet(),
    val enabled: Boolean = true,
) {
    /** True if [dateTime] falls inside this schedule. Overnight windows belong to the day they start. */
    fun isActiveAt(dateTime: LocalDateTime): Boolean {
        if (!enabled || window.isEmpty) return false
        val minute = TimeWindow.minuteOf(dateTime)
        if (!window.contains(minute)) return false
        val startDay = if (window.wrapsMidnight && minute < window.endMinute) {
            dateTime.dayOfWeek.minus(1)
        } else {
            dateTime.dayOfWeek
        }
        return days.isEmpty() || startDay in days
    }

    companion object {
        fun daysToMask(days: Set<DayOfWeek>): Int = days.fold(0) { acc, d -> acc or (1 shl (d.value - 1)) }
        fun maskToDays(mask: Int): Set<DayOfWeek> =
            DayOfWeek.entries.filter { mask and (1 shl (it.value - 1)) != 0 }.toSet()
    }
}
