package com.mindpill.app.audio

import org.junit.Assert.assertEquals
import org.junit.Test

class TrackProgressTest {
    @Test fun `position extrapolates while playing and wraps with the loop`() {
        val p = TrackProgress(positionMs = 100_000, durationMs = 120_000, at = 1_000, playing = true)
        assertEquals(110_000L, p.positionAt(11_000))
        assertEquals(10_000L, p.positionAt(31_000)) // wrapped round the 2-minute loop
        assertEquals(0.5f, TrackProgress(60_000, 120_000, 0, playing = true).fractionAt(0), 0.0001f)
    }

    @Test fun `paused position holds still`() {
        val p = TrackProgress(positionMs = 42_000, durationMs = 120_000, at = 0, playing = false)
        assertEquals(42_000L, p.positionAt(999_999))
    }

    @Test fun `a sleep timer is the timeline - duration, position and seek`() {
        val playing = CalmState(nature = null, tone = null, playing = true)
        val t0 = 1_000_000L
        val s = SleepClock.set(playing, t0, 30)
        assertEquals(30 * 60_000L, s.sleepDurationMs)
        assertEquals(t0 + 30 * 60_000L, s.sleepEndsAt)
        val p = SleepClock.progress(s, t0 + 60_000, elapsedNow = 5_000)!!
        assertEquals(60_000L, p.positionMs)
        assertEquals(30 * 60_000L, p.durationMs)
        assertEquals(120_000L, p.positionAt(65_000)) // extrapolates like a playback state
        assertEquals(30 * 60_000L, p.positionAt(Long.MAX_VALUE / 2)) // and stops at the end (no wrap)

        // Scrub to 20 minutes in: 10 minutes left from now.
        val seeked = SleepClock.seek(s, t0 + 60_000, 20 * 60_000L)
        assertEquals(t0 + 60_000 + 10 * 60_000L, seeked.sleepEndsAt)
        // Scrubbing past the end still leaves the fade-out.
        val end = SleepClock.seek(s, t0, Long.MAX_VALUE)
        assertEquals(t0 + com.mindpill.app.domain.audio.SleepTimer.FADE_MS, end.sleepEndsAt)
    }

    @Test fun `the sleep timer pauses with the sound and resumes where it was`() {
        val t0 = 0L
        val s = SleepClock.set(CalmState(playing = true), t0, 15)
        val paused = SleepClock.pause(s.copy(playing = false, paused = true), t0 + 5 * 60_000L)
        assertEquals(null, paused.sleepEndsAt)            // nothing will stop a paused mix
        assertEquals(10 * 60_000L, paused.sleepLeftMs)
        val p = SleepClock.progress(paused, t0 + 60 * 60_000L, elapsedNow = 0)!!
        assertEquals(5 * 60_000L, p.positionAt(999_999)) // frozen while paused
        val resumed = SleepClock.resume(paused.copy(playing = true, paused = false), t0 + 60 * 60_000L)
        assertEquals(t0 + 70 * 60_000L, resumed.sleepEndsAt)
        assertEquals(null, SleepClock.progress(SleepClock.clear(resumed), 0, 0))
    }
}
