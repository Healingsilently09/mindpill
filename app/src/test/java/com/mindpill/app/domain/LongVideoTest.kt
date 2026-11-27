package com.mindpill.app.domain

import com.mindpill.app.data.settings.AppSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.ZonedDateTime

class LongVideoTest {
    private val now = ZonedDateTime.of(2026, 11, 27, 21, 0, 0, 0, ZoneOffset.UTC)
    private val min = 60_000L

    @Test fun `deep-dive limit blocks once today's long-video time reaches it`() {
        assertFalse(LongVideoPolicy.evaluate(true, 60, 59 * min, now).blocked)
        val d = LongVideoPolicy.evaluate(true, 60, 60 * min, now)
        assertTrue(d.blocked)
        assertEquals(BlockReason.LONG_VIDEO, d.reason)
        assertEquals(LocalDateTime.of(2026, 11, 28, 0, 0), d.until)
        assertEquals("1h 00m of 60m long videos today", d.detail)
    }

    @Test fun `deep-dive limit does nothing when switched off`() {
        assertFalse(LongVideoPolicy.evaluate(false, 15, 300 * min, now).blocked)
    }

    @Test fun `remaining time and fraction`() {
        assertEquals(20 * min, LongVideoPolicy.remainingMs(30, 10 * min))
        assertEquals(0L, LongVideoPolicy.remainingMs(30, 45 * min))
        assertEquals(0.5f, LongVideoPolicy.fraction(30, 15 * min), 0.0001f)
        assertEquals(1f, LongVideoPolicy.fraction(0, 5 * min), 0f)
    }

    @Test fun `only an expanded player counts as watching a long video`() {
        assertTrue(LongVideoDetector.isExpandedPlayer(1080, 1080))   // watch page
        assertTrue(LongVideoDetector.isExpandedPlayer(2400, 2400))   // landscape fullscreen
        assertFalse(LongVideoDetector.isExpandedPlayer(360, 1080))   // miniplayer
        assertFalse(LongVideoDetector.isExpandedPlayer(500, 1080))   // inline preview
        assertFalse(LongVideoDetector.isExpandedPlayer(500, 0))
    }

    @Test fun `long-form tracker tags its segments and reports the open segment`() {
        val t = WatchTimeTracker(kind = WatchKind.LONG_FORM)
        assertEquals(0L, t.openDurationMs(1_000))
        assertNull(t.update(Platform.YOUTUBE, 0))
        assertEquals(40_000L, t.openDurationMs(40_000))
        assertEquals(WatchSegment(0, 90_000, Platform.YOUTUBE, WatchKind.LONG_FORM), t.update(null, 90_000))
    }

    @Test fun `short-form tracker keeps its default kind`() {
        val t = WatchTimeTracker()
        t.update(Platform.YOUTUBE, 0)
        assertEquals(WatchKind.SHORT_FORM, t.update(null, 5_000)!!.kind)
    }

    @Test fun `deep-dive settings default to off with sane bounds`() {
        val s = AppSettings()
        assertFalse(s.longVideoLimitEnabled)
        assertTrue(s.longVideoLimitMinutes in AppSettings.MIN_LONG_MINUTES..AppSettings.MAX_LONG_MINUTES)
        AppSettings.LONG_PRESETS.forEach { assertTrue(it in AppSettings.MIN_LONG_MINUTES..AppSettings.MAX_LONG_MINUTES) }
    }
}
