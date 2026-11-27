package com.mindpill.app.domain

import java.time.DayOfWeek
import java.time.LocalDate

enum class DayResult { SUCCESS, FAILED, TODAY_ON_TRACK, TODAY_OVER, FUTURE, NOT_TRACKED }

/** A "goal day" is any tracked day where reels stayed within the daily limit. */
object StreakCalculator {

    fun isSuccess(total: Int, limit: Int): Boolean = total <= limit

    /**
     * Consecutive goal days ending today. Today counts while it is still within the limit;
     * going over today resets the streak to zero.
     */
    fun current(dayTotals: Map<LocalDate, Int>, limit: Int, today: LocalDate, firstDay: LocalDate): Int {
        if (today.isBefore(firstDay)) return 0
        if (!isSuccess(dayTotals[today] ?: 0, limit)) return 0
        var streak = 1
        var d = today.minusDays(1)
        while (!d.isBefore(firstDay) && isSuccess(dayTotals[d] ?: 0, limit)) {
            streak++
            d = d.minusDays(1)
        }
        return streak
    }

    fun best(dayTotals: Map<LocalDate, Int>, limit: Int, today: LocalDate, firstDay: LocalDate): Int {
        var best = 0
        var run = 0
        var d = firstDay
        while (!d.isAfter(today)) {
            if (isSuccess(dayTotals[d] ?: 0, limit)) {
                run++
                best = maxOf(best, run)
            } else {
                run = 0
            }
            d = d.plusDays(1)
        }
        return best
    }

    /** Completed goal days (today excluded until it is over). */
    fun successDays(dayTotals: Map<LocalDate, Int>, limit: Int, today: LocalDate, firstDay: LocalDate): Int {
        var n = 0
        var d = firstDay
        while (d.isBefore(today)) {
            if (isSuccess(dayTotals[d] ?: 0, limit)) n++
            d = d.plusDays(1)
        }
        return n
    }

    fun resultFor(day: LocalDate, dayTotals: Map<LocalDate, Int>, limit: Int, today: LocalDate, firstDay: LocalDate): DayResult {
        val ok = isSuccess(dayTotals[day] ?: 0, limit)
        return when {
            day.isAfter(today) -> DayResult.FUTURE
            day.isBefore(firstDay) -> DayResult.NOT_TRACKED
            day == today -> if (ok) DayResult.TODAY_ON_TRACK else DayResult.TODAY_OVER
            ok -> DayResult.SUCCESS
            else -> DayResult.FAILED
        }
    }

    /** Monday-first week containing [anyDay]. */
    fun weekOf(anyDay: LocalDate): List<LocalDate> {
        val monday = anyDay.minusDays((anyDay.dayOfWeek.value - DayOfWeek.MONDAY.value).toLong())
        return (0L until 7L).map { monday.plusDays(it) }
    }

    fun weekResults(anyDay: LocalDate, dayTotals: Map<LocalDate, Int>, limit: Int, today: LocalDate, firstDay: LocalDate): List<DayResult> =
        weekOf(anyDay).map { resultFor(it, dayTotals, limit, today, firstDay) }
}
