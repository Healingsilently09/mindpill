package com.mindpill.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDateTime

class ScheduleTest {
    // 2026-11-23 is a Monday.
    private fun at(day: Int, hour: Int, minute: Int = 0) = LocalDateTime.of(2026, 11, day, hour, minute)

    private val weekdays = setOf(DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY, DayOfWeek.FRIDAY)

    @Test fun `overnight window wraps past midnight`() {
        val night = TimeWindow.of(23, 0, 7, 0)
        assertTrue(night.wrapsMidnight)
        assertTrue(night.contains(23 * 60 + 30))
        assertTrue(night.contains(0))
        assertTrue(night.contains(6 * 60 + 59))
        assertFalse(night.contains(7 * 60))
        assertFalse(night.contains(22 * 60 + 59))
        assertFalse(night.contains(12 * 60))
        assertEquals(8 * 60, night.durationMinutes)
    }

    @Test fun `daytime window end is exclusive`() {
        val study = TimeWindow.of(9, 0, 12, 0)
        assertTrue(study.contains(9 * 60))
        assertTrue(study.contains(11 * 60 + 59))
        assertFalse(study.contains(12 * 60))
        assertEquals(180, study.durationMinutes)
    }

    @Test fun `equal start and end is an empty window`() {
        val empty = TimeWindow.of(8, 0, 8, 0)
        assertTrue(empty.isEmpty)
        assertFalse(empty.contains(8 * 60))
        assertEquals(0, empty.durationMinutes)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `minutes outside a day are rejected`() {
        TimeWindow(0, 24 * 60)
    }

    @Test fun `next end rolls to tomorrow when already past`() {
        val night = TimeWindow.of(23, 0, 7, 0)
        assertEquals(at(24, 7), night.nextEnd(at(23, 23, 30)))
        assertEquals(at(24, 7), night.nextEnd(at(24, 5)))
    }

    @Test fun `formats minutes as 12 hour clock`() {
        assertEquals("11 PM", TimeWindow.formatMinute(23 * 60))
        assertEquals("12 AM", TimeWindow.formatMinute(0))
        assertEquals("12 PM", TimeWindow.formatMinute(12 * 60))
        assertEquals("7:30 AM", TimeWindow.formatMinute(7 * 60 + 30))
        assertEquals("9:05 PM", TimeWindow.formatMinute(21 * 60 + 5))
    }

    @Test fun `weekday schedule respects days and enabled flag`() {
        val s = Schedule(1, "Study", TimeWindow.of(9, 0, 12, 0), weekdays)
        assertTrue(s.isActiveAt(at(23, 10)))
        assertFalse(s.isActiveAt(at(23, 12)))
        assertFalse(s.isActiveAt(at(28, 10))) // Saturday
        assertFalse(s.copy(enabled = false).isActiveAt(at(23, 10)))
    }

    @Test fun `overnight schedule belongs to the day it starts`() {
        val friday = Schedule(2, "Late", TimeWindow.of(22, 0, 2, 0), setOf(DayOfWeek.FRIDAY))
        assertTrue(friday.isActiveAt(at(27, 23)))       // Friday night
        assertTrue(friday.isActiveAt(at(28, 1)))        // early Saturday, started Friday
        assertFalse(friday.isActiveAt(at(28, 23)))      // Saturday night
        assertFalse(friday.isActiveAt(at(27, 1)))       // early Friday, started Thursday
    }

    @Test fun `days survive mask round trip`() {
        val days = setOf(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY, DayOfWeek.SUNDAY)
        val mask = Schedule.daysToMask(days)
        assertEquals(0b1000101, mask)
        assertEquals(days, Schedule.maskToDays(mask))
        assertEquals(DayOfWeek.entries.toSet(), Schedule.maskToDays(0b1111111))
    }
}
