package com.mindpill.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek

class DayTimelineTest {

    @Test fun `night lock splits into morning and evening parts`() {
        val segs = DayTimeline.segments(BlockConfig(nightLockEnabled = true, nightWindow = TimeWindow.of(23, 0, 7, 0)), DayOfWeek.MONDAY)
        assertEquals(
            listOf(
                TimelineSegment(0, 420, SegmentKind.NIGHT, "Night Lock"),
                TimelineSegment(1380, 1440, SegmentKind.NIGHT, "Night Lock"),
            ),
            segs,
        )
    }

    @Test fun `disabled locks draw nothing`() {
        assertTrue(DayTimeline.segments(BlockConfig(nightLockEnabled = false), DayOfWeek.MONDAY).isEmpty())
        val off = Schedule(1, "Study", TimeWindow.of(9, 0, 12, 0), enabled = false)
        assertTrue(DayTimeline.segments(BlockConfig(schedules = listOf(off)), DayOfWeek.MONDAY).isEmpty())
    }

    @Test fun `schedules appear only on their days`() {
        val weekdays = Schedule(1, "Study", TimeWindow.of(9, 0, 12, 0), setOf(DayOfWeek.MONDAY, DayOfWeek.FRIDAY))
        val config = BlockConfig(schedules = listOf(weekdays))
        assertEquals(listOf(TimelineSegment(540, 720, SegmentKind.SCHEDULE, "Study")), DayTimeline.segments(config, DayOfWeek.MONDAY))
        assertTrue(DayTimeline.segments(config, DayOfWeek.SATURDAY).isEmpty())
    }

    @Test fun `overnight schedule carries into the next morning`() {
        val late = Schedule(2, "Late", TimeWindow.of(22, 0, 2, 0), setOf(DayOfWeek.FRIDAY))
        val config = BlockConfig(schedules = listOf(late))
        assertEquals(listOf(TimelineSegment(1320, 1440, SegmentKind.SCHEDULE, "Late")), DayTimeline.segments(config, DayOfWeek.FRIDAY))
        assertEquals(listOf(TimelineSegment(0, 120, SegmentKind.SCHEDULE, "Late")), DayTimeline.segments(config, DayOfWeek.SATURDAY))
        assertTrue(DayTimeline.segments(config, DayOfWeek.SUNDAY).isEmpty())
    }
}
