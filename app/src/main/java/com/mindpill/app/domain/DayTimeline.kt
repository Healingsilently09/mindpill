package com.mindpill.app.domain

import java.time.DayOfWeek

enum class SegmentKind { NIGHT, SCHEDULE }

/** A locked stretch of a single day, in minutes [startMinute, endMinute). */
data class TimelineSegment(val startMinute: Int, val endMinute: Int, val kind: SegmentKind, val label: String)

/** Builds the 24h "Your day" bar for the Blocks screen. */
object DayTimeline {

    fun segments(config: BlockConfig, day: DayOfWeek): List<TimelineSegment> {
        val out = mutableListOf<TimelineSegment>()
        if (config.nightLockEnabled) {
            out += split(config.nightWindow, SegmentKind.NIGHT, "Night Lock", startsToday = true, carriedFromYesterday = true)
        }
        for (s in config.schedules) {
            if (!s.enabled) continue
            val everyDay = s.days.isEmpty()
            out += split(
                s.window,
                SegmentKind.SCHEDULE,
                s.name,
                startsToday = everyDay || day in s.days,
                carriedFromYesterday = everyDay || day.minus(1) in s.days,
            )
        }
        return out.sortedBy { it.startMinute }
    }

    private fun split(
        w: TimeWindow,
        kind: SegmentKind,
        label: String,
        startsToday: Boolean,
        carriedFromYesterday: Boolean,
    ): List<TimelineSegment> {
        if (w.isEmpty) return emptyList()
        if (!w.wrapsMidnight) {
            return if (startsToday) listOf(TimelineSegment(w.startMinute, w.endMinute, kind, label)) else emptyList()
        }
        val parts = mutableListOf<TimelineSegment>()
        if (carriedFromYesterday && w.endMinute > 0) parts += TimelineSegment(0, w.endMinute, kind, label)
        if (startsToday) parts += TimelineSegment(w.startMinute, MINUTES_PER_DAY, kind, label)
        return parts
    }
}
