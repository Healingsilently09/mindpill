package com.mindpill.app.domain.island

import com.mindpill.app.domain.clock.HabitTimer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class IslandPolicyTest {
    private val now = 1_000_000L
    private fun running(id: Long, endsIn: Long) = HabitTimer(id, "Study $id", "📚", 25 * 60_000L).start(now).copy(endsAt = now + endsIn)
    private val audio = IslandActivity.Audio("Heavy Rain", "🌧️", playing = true)

    @Test fun `hidden when off, when MindPill is open, or when nothing is active`() {
        assertNull(IslandPolicy.model(false, false, listOf(running(1, 60_000)), audio))
        assertNull(IslandPolicy.model(true, true, listOf(running(1, 60_000)), audio))
        assertNull(IslandPolicy.model(true, false, emptyList(), null))
        // Finished timers don't keep it open.
        assertNull(IslandPolicy.model(true, false, listOf(running(1, 0).finish()), null))
    }

    @Test fun `the timer ending soonest leads and audio rides along`() {
        val m = IslandPolicy.model(true, false, listOf(running(1, 600_000), running(2, 60_000)), audio)!!
        val lead = m.primary as IslandActivity.Timer
        assertEquals(2L, lead.timer.id)
        assertEquals(1, lead.others)
        assertEquals(audio, m.secondary)
        assertTrue(IslandPolicy.needsTicks(m))
    }

    @Test fun `audio alone shows without ticking`() {
        val m = IslandPolicy.model(true, false, emptyList(), audio)!!
        assertEquals(audio, m.primary)
        assertFalse(IslandPolicy.needsTicks(m))
    }

    @Test fun `paused timers stay visible and say so`() {
        val paused = running(1, 90_000).pause(now)
        val m = IslandPolicy.model(true, false, listOf(paused), null)!!
        assertEquals("Paused 1:30", IslandPolicy.timerText((m.primary as IslandActivity.Timer).timer, now))
        assertFalse(IslandPolicy.needsTicks(m))
    }
}
