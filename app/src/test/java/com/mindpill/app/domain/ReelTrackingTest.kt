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
        assertFalse(c.onScroll(ig, 1, 1, 4000))    // swiping back is a rewatch, never a new reel
    }

    @Test fun `ignores jittery index flips`() {
        val c = SwipeCounter(minIntervalMs = 350)
        val yt = Platform.YOUTUBE
        c.onScroll(yt, 5, 5, 0)
        assertTrue(c.onScroll(yt, 6, 6, 1000))
        assertFalse(c.onScroll(yt, 5, 5, 1100))    // bounce back
        assertFalse(c.onScroll(yt, 6, 6, 2000))    // ...and forward again: still the same reel
        assertTrue(c.onScroll(yt, 7, 7, 3000))
    }

    @Test fun `back-scrolling 5 to 6 to 5 to 6 never re-counts`() {
        val c = SwipeCounter()
        val ig = Platform.INSTAGRAM
        c.onScroll(ig, 4, 4, 0)
        assertTrue(c.onScroll(ig, 5, 5, 1_000))
        assertTrue(c.onScroll(ig, 6, 6, 2_000))
        var t = 3_000L
        repeat(5) {
            assertFalse(c.onScroll(ig, 5, 5, t)); t += 1_000
            assertFalse(c.onScroll(ig, 6, 6, t)); t += 1_000
        }
        assertTrue(c.onScroll(ig, 7, 7, t))         // only a genuinely new reel counts
    }

    @Test fun `going back several reels and returning counts nothing until past the furthest`() {
        val c = SwipeCounter()
        val yt = Platform.YOUTUBE
        c.onScroll(yt, 0, 0, 0)
        (1..10).forEach { assertTrue(c.onScroll(yt, it, it, it * 1_000L)) }
        (9 downTo 3).forEach { assertFalse(c.onScroll(yt, it, it, 20_000L + (10 - it) * 1_000L)) }
        (4..10).forEach { assertFalse(c.onScroll(yt, it, it, 40_000L + it * 1_000L)) }
        assertTrue(c.onScroll(yt, 11, 11, 60_000))
    }

    @Test fun `comment and share sheets keep the session`() {
        val c = SwipeCounter(sessionGapMs = 5 * 60_000L)
        val ig = Platform.INSTAGRAM
        c.onScroll(ig, 0, 0, 0)
        assertTrue(c.onScroll(ig, 1, 1, 1_000))
        assertTrue(c.onScroll(ig, 2, 2, 2_000))
        c.onSurfaceLeft(ig, 3_000)                   // comments sheet opens
        assertFalse(c.onScroll(ig, 2, 2, 20_000))    // back on the same reel
        assertFalse(c.onScroll(ig, 1, 1, 21_000))    // and the one before it
        assertFalse(c.onScroll(ig, 2, 2, 22_000))
        assertTrue(c.onScroll(ig, 3, 3, 23_000))
    }

    @Test fun `a long break starts a fresh session`() {
        val c = SwipeCounter(sessionGapMs = 60_000L)
        val ig = Platform.INSTAGRAM
        c.onScroll(ig, 0, 0, 0)
        assertTrue(c.onScroll(ig, 1, 1, 1_000))
        c.onSurfaceLeft(ig, 2_000)
        assertFalse(c.onScroll(ig, 0, 0, 200_000))   // new visit: the reel on screen is the baseline
        assertTrue(c.onScroll(ig, 1, 1, 201_000))
    }

    @Test fun `fingerprints catch a rewatch after the feed refreshes`() {
        val c = SwipeCounter()
        val ig = Platform.INSTAGRAM
        c.onScroll(ig, 0, 0, 0, "@alice dance")
        assertTrue(c.onScroll(ig, 1, 1, 1_000, "@bob cooking"))
        assertTrue(c.onScroll(ig, 2, 2, 2_000, "@carol cats"))
        // Pull-to-refresh: index 0 now holds a different, unseen reel: that's a new one.
        assertTrue(c.onScroll(ig, 0, 0, 3_000, "@dave surf"))
        assertFalse(c.onScroll(ig, 1, 1, 4_000, "@bob cooking"))  // seen before the refresh: rewatch
        assertTrue(c.onScroll(ig, 2, 2, 5_000, "@erin travel"))
    }

    @Test fun `static labels can't pose as fingerprints`() {
        val c = SwipeCounter()
        val yt = Platform.YOUTUBE
        c.onScroll(yt, 0, 0, 0, "subscribe")
        // The same text at every position identifies nothing, so counting carries on normally.
        assertTrue(c.onScroll(yt, 1, 1, 1_000, "subscribe"))
        assertTrue(c.onScroll(yt, 2, 2, 2_000, "subscribe"))
        assertTrue(c.onScroll(yt, 3, 3, 3_000, "subscribe"))
    }

    @Test fun `instagram and youtube keep separate feed memories`() {
        val c = SwipeCounter()
        c.onScroll(Platform.INSTAGRAM, 0, 0, 0)
        assertTrue(c.onScroll(Platform.INSTAGRAM, 1, 1, 1_000))
        c.onSurfaceLeft(Platform.INSTAGRAM, 1_500)
        c.onScroll(Platform.YOUTUBE, 0, 0, 2_000)
        assertTrue(c.onScroll(Platform.YOUTUBE, 1, 1, 3_000))
        c.onSurfaceLeft(Platform.YOUTUBE, 3_500)
        assertFalse(c.onScroll(Platform.INSTAGRAM, 1, 1, 4_000)) // back on Instagram: still remembered
        assertTrue(c.onScroll(Platform.INSTAGRAM, 2, 2, 5_000))
    }

    @Test fun `reel fingerprints skip counters and keep creator and caption`() {
        assertEquals("@alice\u0001sunset in lisbon", ReelFingerprint.of(listOf("1.2K", "@alice", "34 comments", "Sunset in Lisbon", "")))
        assertNull(ReelFingerprint.of(listOf("12", "5.6M", "ok")))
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

    @Test fun `recycled positions never freeze the count`() {
        // The pager trims old items, so positions come round again after a dozen reels.
        val c = SwipeCounter()
        val ig = Platform.INSTAGRAM
        c.onScroll(ig, 0, 0, 0)
        var t = 1_000L
        var counted = 0
        repeat(3) { lap ->
            (1..9).forEach { i -> if (c.onScroll(ig, i, i, t)) counted++; t += 1_000 }
            // Trim: the next reel reports a lower position (9 -> 2) without any back-swipe.
            assertFalse("lap $lap re-anchors", c.onScroll(ig, 1, 1, t)); t += 1_000
        }
        assertTrue("counted $counted of 27 forward swipes", counted >= 24)
        assertTrue(c.onScroll(ig, 2, 2, t)) // and it keeps counting
    }

    @Test fun `a fingerprint turns a reused position into a counted reel`() {
        val c = SwipeCounter()
        val yt = Platform.YOUTUBE
        c.onScroll(yt, 0, 0, 0, "@a")
        (1..9).forEach { assertTrue(c.onScroll(yt, it, it, it * 1_000L, "@r$it")) }
        // Re-indexed list: position 3 now shows a reel never seen before.
        assertTrue(c.onScroll(yt, 3, 3, 20_000, "@fresh"))
        // ...while scrolling back onto a seen reel never counts, whatever its position.
        assertFalse(c.onScroll(yt, 2, 2, 21_000, "@r9"))
    }

    @Test fun `leaving the app starts a fresh session`() {
        val c = SwipeCounter()
        val ig = Platform.INSTAGRAM
        c.onScroll(ig, 0, 0, 0)
        assertTrue(c.onScroll(ig, 1, 1, 1_000))
        c.onAppExit(ig)
        assertFalse(c.onScroll(ig, 5, 5, 2_000)) // reopened: the reel on screen is the new baseline
        assertTrue(c.onScroll(ig, 6, 6, 3_000))
    }

    @Test fun `ads hold a place in the feed but never count`() {
        val c = SwipeCounter()
        val ig = Platform.INSTAGRAM
        c.onScroll(ig, 0, 0, 0)
        assertTrue(c.onScroll(ig, 1, 1, 1_000))
        assertFalse(c.onScroll(ig, 2, 2, 2_000, countable = false))  // sponsored reel
        assertTrue(c.onScroll(ig, 3, 3, 3_000))                      // the next real reel counts
        assertFalse(c.onScroll(ig, 2, 2, 4_000, countable = false))  // back over the ad
        assertFalse(c.onScroll(ig, 3, 3, 5_000))                     // and forward: a rewatch
        assertTrue(c.onScroll(ig, 4, 4, 6_000))
    }

    @Test fun `ads are recognised by their label, sponsored creator content is not an ad`() {
        assertTrue(ReelCardClassifier.isAd(listOf("@brand", "Sponsored", "Shop now")))
        assertTrue(ReelCardClassifier.isAd(listOf("Ad · 0:15", "Visit advertiser")))
        assertTrue(ReelCardClassifier.isAd(listOf(" AD ")))
        assertFalse(ReelCardClassifier.isAd(listOf("@creator", "Paid partnership with brand", "Adventure time")))
        assertFalse(ReelCardClassifier.isAd(listOf("Paid promotion", "@creator")))
    }

    @Test fun `only a list that fills the screen is treated as the reels pager`() {
        assertTrue(ReelCardClassifier.isFullScreenPager(1080, 2200, 1080, 2340))
        assertFalse(ReelCardClassifier.isFullScreenPager(1080, 1300, 1080, 2340)) // comment sheet
        assertFalse(ReelCardClassifier.isFullScreenPager(1080, 260, 1080, 2340))  // share row
        assertFalse(ReelCardClassifier.isFullScreenPager(0, 0, 0, 0))
    }

    @Test fun `swipe memory survives a restart and holds no caption text`() {
        val before = SwipeCounter()
        val ig = Platform.INSTAGRAM
        before.onScroll(ig, 0, 0, 0, "@alice dance")
        assertTrue(before.onScroll(ig, 1, 1, 1_000, "@bob cooking"))
        assertTrue(before.onScroll(ig, 2, 2, 2_000, "@carol cats"))
        assertTrue(before.dirty)
        val saved = before.snapshot(3_000)
        assertFalse(before.dirty)
        assertFalse("captions must not be stored", saved.contains("bob") || saved.contains("cooking"))

        val after = SwipeCounter()
        after.restore(saved, 60_000)
        assertFalse(after.onScroll(ig, 1, 1, 61_000, "@bob cooking")) // still a rewatch after restart
        assertFalse(after.onScroll(ig, 2, 2, 62_000, "@carol cats"))
        assertTrue(after.onScroll(ig, 3, 3, 63_000, "@dave surf"))
    }

    @Test fun `stale or broken saved memory is ignored`() {
        val before = SwipeCounter(sessionGapMs = 60_000)
        before.onScroll(Platform.YOUTUBE, 0, 0, 0)
        before.onScroll(Platform.YOUTUBE, 1, 1, 1_000)
        val saved = before.snapshot(2_000)
        val later = SwipeCounter(sessionGapMs = 60_000)
        later.restore(saved, 2_000 + 10 * 60_000L)
        assertFalse(later.onScroll(Platform.YOUTUBE, 1, 1, 700_000)) // fresh baseline, nothing carried over
        assertTrue(later.onScroll(Platform.YOUTUBE, 2, 2, 701_000))
        SwipeCounter().restore("garbage\nINSTAGRAM\u0002x", 0) // must not throw
    }

    @Test fun `rewinding 6 to 7 to 6 to 7 counts 7 once and steps stay reversible`() {
        val c = SwipeCounter()
        val yt = Platform.YOUTUBE
        c.onScroll(yt, 5, 5, 0)
        assertTrue(c.onScroll(yt, 6, 6, 1_000))
        assertTrue(c.onScroll(yt, 7, 7, 2_000))
        var t = 3_000L
        repeat(4) {
            assertFalse(c.onScroll(yt, 6, 6, t)); t += 1_000   // step back
            assertFalse(c.onScroll(yt, 7, 7, t)); t += 1_000   // step forward again: a rewatch
        }
        // Two back, two forward: still nothing new; the next one is.
        assertFalse(c.onScroll(yt, 6, 6, t)); t += 1_000
        assertFalse(c.onScroll(yt, 5, 5, t)); t += 1_000
        assertFalse(c.onScroll(yt, 6, 6, t)); t += 1_000
        assertFalse(c.onScroll(yt, 7, 7, t)); t += 1_000
        assertTrue(c.onScroll(yt, 8, 8, t))
    }

    @Test fun `photo posts without a player are skipped once players are reliably seen`() {
        val gate = VideoGate(window = 12, minShare = 0.5f, minSamples = 4)
        val ig = Platform.INSTAGRAM
        // Until players have been seen on most cards, a missing player is not trusted.
        assertEquals(VideoGate.Verdict.VIDEO, gate.firstLook(ig, false))
        repeat(6) { assertEquals(VideoGate.Verdict.VIDEO, gate.firstLook(ig, true)) }
        // A photo post in a video feed: looked at again, still no player, so it doesn't count.
        assertEquals(VideoGate.Verdict.RECHECK, gate.firstLook(ig, false))
        assertEquals(VideoGate.Verdict.RECHECK, gate.recheck(ig, false, last = false))
        assertEquals(VideoGate.Verdict.NOT_VIDEO, gate.recheck(ig, false, last = true))
        assertEquals(VideoGate.Verdict.VIDEO, gate.firstLook(ig, true))
    }

    @Test fun `a player that attaches after the swipe settles still counts, every time`() {
        val gate = VideoGate(window = 12, minShare = 0.5f, minSamples = 4)
        val ig = Platform.INSTAGRAM
        repeat(8) { gate.firstLook(ig, true) }
        // The bug: 2-3 reels in a row whose player wasn't attached yet at the settle froze the count.
        repeat(5) {
            assertEquals(VideoGate.Verdict.RECHECK, gate.firstLook(ig, false))
            assertEquals(VideoGate.Verdict.VIDEO, gate.recheck(ig, true, last = false))
        }
        // And those late players kept the gate's trust: a real photo is still recognised.
        assertTrue(gate.trusted(ig))
        assertEquals(VideoGate.Verdict.RECHECK, gate.firstLook(ig, false))
        assertEquals(VideoGate.Verdict.NOT_VIDEO, gate.recheck(ig, false, last = true))
    }

    @Test fun `a card swiped past before its second look counts and teaches nothing`() {
        val gate = VideoGate(window = 12, minShare = 0.5f, minSamples = 4)
        val yt = Platform.YOUTUBE
        repeat(6) { gate.firstLook(yt, true) }
        repeat(20) {
            assertEquals(VideoGate.Verdict.RECHECK, gate.firstLook(yt, false))
            assertEquals(VideoGate.Verdict.VIDEO, gate.superseded(yt))
        }
        assertTrue(gate.trusted(yt))
    }

    @Test fun `an app version that hides its player can never freeze counting`() {
        val gate = VideoGate(window = 12, minShare = 0.5f, minSamples = 4)
        val yt = Platform.YOUTUBE
        repeat(6) { gate.firstLook(yt, true) }
        // After an update no card shows a player any more: soon every card counts again.
        val results = (1..12).map {
            when (gate.firstLook(yt, false)) {
                VideoGate.Verdict.RECHECK -> gate.recheck(yt, false, last = true)
                else -> VideoGate.Verdict.VIDEO
            }
        }
        assertTrue(results.takeLast(4).all { it == VideoGate.Verdict.VIDEO })
    }

    @Test fun `the node budget allows 35 fetches per 16 ms frame`() {
        var now = 1_000L
        val budget = FrameBudget(perFrame = 35, frameMs = 16, clock = { now })
        repeat(35) { assertEquals(0L, budget.take()) }
        assertEquals(16L, budget.take()) // the 36th waits for the next frame
        now += 10
        assertEquals(6L, budget.take())
        now += 6
        repeat(35) { assertEquals(0L, budget.take()) }
        assertTrue(budget.take() > 0)
    }

    @Test fun `live counts rise at once, follow the database and never go down`() {
        val c = LiveCounts()
        val day = 20_000L
        val ig = Platform.INSTAGRAM
        c.sawDb(day, ig, 10)
        assertEquals(11, c.counted(day, ig))      // shown instantly, before the write lands
        assertEquals(12, c.counted(day, ig))
        c.sawDb(day, ig, 11)                      // the batch is halfway written: no dip
        assertEquals(12, c.current(day, ig))
        c.sawDb(day, ig, 12)
        assertEquals(12, c.current(day, ig))      // caught up: no double count
        c.sawDb(day, ig, 40)                      // a cloud restore added reels
        assertEquals(40, c.current(day, ig))
        assertEquals(41, c.counted(day, ig))
        assertEquals(0, c.current(day, Platform.YOUTUBE)) // platforms are independent
        assertEquals(0, c.current(day + 1, ig))           // and so are days
    }

    @Test fun `shorts without positions count once per swipe and never on a swipe back`() {
        val c = SwipeCounter()
        val yt = Platform.YOUTUBE
        var t = 10_000L
        fun short(handle: String, caption: String) = ReelFingerprint.ofPlayer(listOf("Shorts", "Subscribe", handle, caption, "2.5k", "Share", "Remix"))
        val a = short("@AriesS8uL", "POV of Soul Fan #pubgmobile #bgmi")
        val b = short("@MRB", "TRY NOT TO LAUGH wait for end")
        val d = short("@Joker", "Joker maan hi nahi raha bhai")
        assertTrue(c.onIndexlessSwipe(yt, t, a)); t += 5_000   // swipe to A
        assertTrue(c.onIndexlessSwipe(yt, t, b)); t += 5_000   // swipe to B
        assertFalse(c.onIndexlessSwipe(yt, t, a)); t += 5_000  // swipe back up to A: a rewatch
        assertFalse(c.onIndexlessSwipe(yt, t, b)); t += 5_000  // and down to B again
        assertTrue(c.onIndexlessSwipe(yt, t, d)); t += 5_000   // a new one
        // Nothing readable, swipe known to go forward: at most one per swipe interval.
        assertTrue(c.onIndexlessSwipe(yt, t, null, forward = true))
        assertFalse(c.onIndexlessSwipe(yt, t + 200, null, forward = true))
        // Nothing readable and no direction: could be a swipe back, never +1.
        assertFalse(c.onIndexlessSwipe(yt, t + 5_000, null))
    }

    @Test fun `59 then 60 then a swipe back stays at 60, readable or not`() {
        val c = SwipeCounter()
        val yt = Platform.YOUTUBE
        var t = 10_000L
        var count = 59
        val s59 = ReelFingerprint.ofPlayer(listOf("@a", "short fifty nine caption"))
        val s60 = ReelFingerprint.ofPlayer(listOf("@b", "short sixty caption here"))
        c.onIndexlessSwipe(yt, t, s59, forward = true); t += 3_000
        if (c.onIndexlessSwipe(yt, t, s60, forward = true)) count++; t += 3_000
        assertEquals(60, count)
        // Back up, every way it can look: known direction, unknown direction, unreadable.
        if (c.onIndexlessSwipe(yt, t, s59, forward = false)) count++; t += 3_000
        if (c.onIndexlessSwipe(yt, t, s60)) count++; t += 3_000
        if (c.onIndexlessSwipe(yt, t, s59)) count++; t += 3_000
        if (c.onIndexlessSwipe(yt, t, null)) count++; t += 3_000
        if (c.onIndexlessSwipe(yt, t, null, forward = false)) count++
        assertEquals(60, count)
    }

    @Test fun `a swipe back with no direction onto the short just seen never adds one`() {
        val c = SwipeCounter()
        val yt = Platform.YOUTUBE
        var t = 10_000L
        val a = ReelFingerprint.ofPlayer(listOf("@one", "first caption long enough"))
        val b = ReelFingerprint.ofPlayer(listOf("@two", "second caption long enough"))
        assertTrue(c.onIndexlessSwipe(yt, t, a)); t += 3_000
        assertTrue(c.onIndexlessSwipe(yt, t, b)); t += 3_000
        // A drag that snapped back to B (or a read that still saw B): no +1, even though the
        // pages looked like they were moving forward.
        assertFalse(c.onIndexlessSwipe(yt, t, b, forward = true)); t += 3_000
        assertFalse(c.onIndexlessSwipe(yt, t, a)) // back up to A: a rewatch
    }

    @Test fun `a back swipe never counts, with or without readable text`() {
        val c = SwipeCounter()
        val yt = Platform.YOUTUBE
        var t = 10_000L
        val a = ReelFingerprint.ofPlayer(listOf("@one", "first caption long enough"))
        val b = ReelFingerprint.ofPlayer(listOf("@two", "second caption long enough"))
        val unseen = ReelFingerprint.ofPlayer(listOf("@zero", "a short from before tracking began"))
        assertTrue(c.onIndexlessSwipe(yt, t, a, forward = true)); t += 3_000
        assertTrue(c.onIndexlessSwipe(yt, t, b, forward = true)); t += 3_000
        assertFalse(c.onIndexlessSwipe(yt, t, a, forward = false)); t += 3_000      // back up to A
        assertFalse(c.onIndexlessSwipe(yt, t, unseen, forward = false)); t += 3_000 // further back: never seen, still no
        assertFalse(c.onIndexlessSwipe(yt, t, null, forward = false)); t += 3_000   // unreadable and back: no
        assertFalse(c.onIndexlessSwipe(yt, t, unseen, forward = true)); t += 3_000  // forward to one seen going back: rewatch
        assertFalse(c.onIndexlessSwipe(yt, t, a, forward = true)); t += 3_000
        assertFalse(c.onIndexlessSwipe(yt, t, b, forward = true)); t += 3_000
        assertTrue(c.onIndexlessSwipe(yt, t, null, forward = true))                 // unreadable, forward: counts by time
    }

    @Test fun `with positions, a backward step never counts even for text not seen before`() {
        val c = SwipeCounter()
        val ig = Platform.INSTAGRAM
        var t = 10_000L
        assertFalse(c.onScroll(ig, 5, 5, t, "reel five")); t += 2_000 // already on screen
        assertTrue(c.onScroll(ig, 6, 6, t, "reel six")); t += 2_000
        // Back to 5, whose text reads differently now: still a back swipe.
        assertFalse(c.onScroll(ig, 5, 5, t, "reel five, caption expanded")); t += 2_000
        assertFalse(c.onScroll(ig, 4, 4, t, "reel four")); t += 2_000
        assertFalse(c.onScroll(ig, 5, 5, t, "reel five")); t += 2_000
        assertFalse(c.onScroll(ig, 6, 6, t, "reel six")); t += 2_000
        assertTrue(c.onScroll(ig, 7, 7, t, "reel seven"))
    }

    @Test fun `a static fingerprint repeating on every swipe never freezes the count`() {
        val c = SwipeCounter()
        val yt = Platform.YOUTUBE
        var t = 10_000L
        // The only readable text is a banner every Short shows: the same "identity" each time.
        val banner = ReelFingerprint.ofPlayer(listOf("@youtube", "Watch more Shorts on YouTube"))
        assertTrue(c.onIndexlessSwipe(yt, t, banner)); t += 3_000  // first swipe counts
        // Same identity again with no known direction: could be a swipe back, so no +1; but the
        // text is now known to be static (ambiguous)...
        assertFalse(c.onIndexlessSwipe(yt, t, banner)); t += 3_000
        // ...so from here on every swipe known to go forward counts by time: no freeze.
        repeat(10) {
            assertTrue(c.onIndexlessSwipe(yt, t, banner, forward = true))
            t += 3_000
        }
        // Real identities still work alongside it, rewatches included.
        val x = ReelFingerprint.ofPlayer(listOf("@creator", "A caption that is long enough"))
        assertTrue(c.onIndexlessSwipe(yt, t, x)); t += 3_000
        assertTrue(c.onIndexlessSwipe(yt, t, banner, forward = true)); t += 3_000
        assertFalse(c.onIndexlessSwipe(yt, t, x))
    }

    @Test fun `a short is identified by its channel and caption, not toolbar labels`() {
        val one = ReelFingerprint.ofPlayer(listOf("Shorts", "Search", "@AriesS8uL", "Subscribe", "POV of Soul Fan #pubgmobile", "59"))
        val two = ReelFingerprint.ofPlayer(listOf("Shorts", "Search", "@AriesS8uL", "Subscribe", "Another day another clutch", "61"))
        assertTrue(one != null && two != null && one != two)
        assertNull(ReelFingerprint.ofPlayer(listOf("Shorts", "Search", "Subscribe", "Share", "2.5k")))
    }

    @Test fun `video surfaces are recognised by class or id`() {
        assertTrue(ReelCardClassifier.isVideoSurface("android.view.TextureView", null))
        assertTrue(ReelCardClassifier.isVideoSurface("android.widget.FrameLayout", "com.instagram.android:id/clips_video_container"))
        // Instagram's media container also holds photo posts: not proof of a video.
        assertFalse(ReelCardClassifier.isVideoSurface("android.widget.FrameLayout", "com.instagram.android:id/clips_media_component"))
        assertTrue(ReelCardClassifier.isVideoClass("android.view.SurfaceView"))
        assertFalse(ReelCardClassifier.isVideoClass("android.widget.FrameLayout"))
        assertTrue(ReelCardClassifier.isVideoSurface(null, "com.google.android.youtube:id/reel_watch_player"))
        assertFalse(ReelCardClassifier.isVideoSurface("android.widget.ImageView", "com.instagram.android:id/carousel_image"))
    }
}
