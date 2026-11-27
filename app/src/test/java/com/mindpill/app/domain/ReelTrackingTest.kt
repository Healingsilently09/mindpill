package com.mindpill.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneOffset

class ReelTrackingTest {

    @Test fun `counts one reel per settled swipe`() {
        val c = SwipeCounter()
        val ig = Platform.INSTAGRAM
        assertFalse(c.onScroll(ig, 0, 0, 0))       // reel already on screen
        assertFalse(c.onScroll(ig, 0, 1, 100))     // swipe in flight
        assertFalse(c.onScroll(ig, 0, 1, 200))
        assertTrue(c.onScroll(ig, 1, 1, 400))      // settled on next reel
        assertFalse(c.onScroll(ig, 1, 1, 500))     // same reel, more events
        assertTrue(c.onScroll(ig, 2, 2, 2000))
        assertTrue(c.onScroll(ig, 1, 1, 4000))     // swiping back also counts
    }

    @Test fun `ignores jittery index flips`() {
        val c = SwipeCounter(minIntervalMs = 350)
        val yt = Platform.YOUTUBE
        c.onScroll(yt, 5, 5, 0)
        assertTrue(c.onScroll(yt, 6, 6, 1000))
        assertFalse(c.onScroll(yt, 5, 5, 1100))    // bounce within 350ms
        assertTrue(c.onScroll(yt, 6, 6, 2000))
    }

    @Test fun `falls back to debounce without indices`() {
        val c = SwipeCounter(fallbackIntervalMs = 900)
        val yt = Platform.YOUTUBE
        assertTrue(c.onScroll(yt, -1, -1, 0))
        assertFalse(c.onScroll(yt, -1, -1, 500))
        assertTrue(c.onScroll(yt, -1, -1, 1000))
    }

    @Test fun `switching platform or resetting starts a fresh baseline`() {
        val c = SwipeCounter()
        c.onScroll(Platform.INSTAGRAM, 3, 3, 0)
        assertTrue(c.onScroll(Platform.INSTAGRAM, 4, 4, 1000))
        assertFalse(c.onScroll(Platform.YOUTUBE, 10, 10, 2000))
        assertTrue(c.onScroll(Platform.YOUTUBE, 11, 11, 3000))
        c.reset()
        assertFalse(c.onScroll(Platform.YOUTUBE, 12, 12, 4000))
    }

    @Test fun `watch tracker emits a segment when leaving the surface`() {
        val t = WatchTimeTracker()
        assertNull(t.update(Platform.INSTAGRAM, 0))
        assertNull(t.update(Platform.INSTAGRAM, 1_000))
        assertEquals(WatchSegment(0, 61_000, Platform.INSTAGRAM), t.update(null, 61_000))
        assertNull(t.activePlatform)
    }

    @Test fun `switching surfaces closes the previous segment`() {
        val t = WatchTimeTracker()
        t.update(Platform.INSTAGRAM, 0)
        assertEquals(WatchSegment(0, 5_000, Platform.INSTAGRAM), t.update(Platform.YOUTUBE, 5_000))
        assertEquals(WatchSegment(5_000, 1_000, Platform.YOUTUBE), t.update(null, 6_000))
    }

    @Test fun `flush splits a long session`() {
        val t = WatchTimeTracker()
        t.update(Platform.YOUTUBE, 0)
        assertEquals(WatchSegment(0, 30_000, Platform.YOUTUBE), t.flush(30_000))
        assertEquals(WatchSegment(30_000, 15_000, Platform.YOUTUBE), t.update(null, 45_000))
        assertNull(t.flush(60_000))
    }

    @Test fun `segments are capped to avoid runaway time`() {
        val t = WatchTimeTracker(maxSegmentMs = 15 * 60_000L)
        t.update(Platform.INSTAGRAM, 0)
        assertEquals(15 * 60_000L, t.update(null, 2 * 3_600_000L)!!.durationMs)
    }

    @Test fun `aggregates hourly and per platform`() {
        val h = 3_600_000L
        val events = listOf(
            ReelEvent(0, Platform.INSTAGRAM),
            ReelEvent(10 * 60_000L, Platform.YOUTUBE),
            ReelEvent(13 * h + 5, Platform.INSTAGRAM),
            ReelEvent(23 * h + 59 * 60_000L, Platform.INSTAGRAM),
        )
        val hourly = StatsAggregator.hourly(events, ZoneOffset.UTC)
        assertEquals(2, hourly[0])
        assertEquals(1, hourly[13])
        assertEquals(1, hourly[23])
        assertEquals(4, hourly.sum())
        assertEquals(mapOf(Platform.INSTAGRAM to 3, Platform.YOUTUBE to 1), StatsAggregator.byPlatform(events))
    }

    @Test fun `daily totals fill empty days with zero`() {
        val day = 86_400_000L
        val events = listOf(ReelEvent(0, Platform.INSTAGRAM), ReelEvent(2 * day + 5, Platform.YOUTUBE), ReelEvent(2 * day + 9, Platform.YOUTUBE))
        val from = java.time.LocalDate.of(1970, 1, 1)
        assertEquals(listOf(1, 0, 2, 0), StatsAggregator.dailyTotals(events, from, from.plusDays(3), ZoneOffset.UTC))
    }

    @Test fun `formats durations compactly`() {
        assertEquals("0m", StatsAggregator.formatDuration(0))
        assertEquals("45s", StatsAggregator.formatDuration(45_000))
        assertEquals("12m", StatsAggregator.formatDuration(12 * 60_000L))
        assertEquals("1h 05m", StatsAggregator.formatDuration(65 * 60_000L))
    }
}
