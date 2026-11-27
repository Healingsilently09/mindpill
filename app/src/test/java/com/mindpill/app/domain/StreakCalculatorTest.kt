package com.mindpill.app.domain

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate

class StreakCalculatorTest {
    private val today = LocalDate.of(2026, 11, 27) // Friday
    private val first = today.minusDays(9)
    private val limit = 50

    private val totals = (0L..9L).associate { offset ->
        val day = today.minusDays(offset)
        day to if (offset == 4L) 80 else 20
    }

    @Test fun `current streak counts back from today to the last miss`() {
        assertEquals(4, StreakCalculator.current(totals, limit, today, first))
    }

    @Test fun `going over today resets the streak`() {
        assertEquals(0, StreakCalculator.current(totals + (today to 51), limit, today, first))
    }

    @Test fun `exactly at the limit is still a goal day`() {
        assertEquals(4, StreakCalculator.current(totals + (today to 50), limit, today, first))
    }

    @Test fun `days without reels count as goal days but not before first use`() {
        assertEquals(10, StreakCalculator.current(emptyMap(), limit, today, first))
        assertEquals(1, StreakCalculator.current(emptyMap(), limit, today, today))
    }

    @Test fun `best streak finds the longest run`() {
        assertEquals(5, StreakCalculator.best(totals, limit, today, first))
    }

    @Test fun `goal days exclude today`() {
        assertEquals(8, StreakCalculator.successDays(totals, limit, today, first))
    }

    @Test fun `week starts on Monday`() {
        val week = StreakCalculator.weekOf(LocalDate.of(2026, 11, 25))
        assertEquals(LocalDate.of(2026, 11, 23), week.first())
        assertEquals(DayOfWeek.SUNDAY, week.last().dayOfWeek)
        assertEquals(7, week.size)
    }

    @Test fun `week results mark past, today and future`() {
        val results = StreakCalculator.weekResults(today, totals, limit, today, first)
        assertEquals(
            listOf(
                DayResult.FAILED,          // Mon 23rd (offset 4)
                DayResult.SUCCESS,
                DayResult.SUCCESS,
                DayResult.SUCCESS,
                DayResult.TODAY_ON_TRACK,  // Fri 27th
                DayResult.FUTURE,
                DayResult.FUTURE,
            ),
            results,
        )
        assertEquals(DayResult.NOT_TRACKED, StreakCalculator.resultFor(first.minusDays(1), totals, limit, today, first))
        assertEquals(DayResult.TODAY_OVER, StreakCalculator.resultFor(today, mapOf(today to 99), limit, today, first))
    }
}
