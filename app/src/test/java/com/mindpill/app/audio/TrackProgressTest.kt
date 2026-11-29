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
}
