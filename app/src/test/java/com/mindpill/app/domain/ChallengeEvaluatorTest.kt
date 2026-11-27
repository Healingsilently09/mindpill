package com.mindpill.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class ChallengeEvaluatorTest {
    private val today = LocalDate.of(2026, 11, 27)
    private val limit = 50

    private fun summary(vararg hours: Int): DaySummary {
        val hourly = IntArray(24)
        hours.forEach { hourly[it]++ }
        return DaySummary(hours.size, hourly)
    }

    private fun eval(id: String, start: LocalDate, data: Map<LocalDate, DaySummary>) =
        ChallengeEvaluator.evaluate(ChallengeCatalog.byId(id)!!, start, today, limit) { data[it] ?: DaySummary.Empty }

    @Test fun `cold turkey stays active through a clean day and completes the next`() {
        val active = eval("cold_turkey", today, emptyMap())
        assertEquals(ChallengeStatus.ACTIVE, active.status)
        assertEquals(0, active.daysDone)
        assertTrue(active.todayOnTrack)

        val done = eval("cold_turkey", today.minusDays(1), emptyMap())
        assertEquals(ChallengeStatus.COMPLETED, done.status)
        assertEquals(1f, done.fraction, 0f)
    }

    @Test fun `breaking the rule today fails immediately`() {
        val p = eval("cold_turkey", today, mapOf(today to summary(9)))
        assertEquals(ChallengeStatus.FAILED, p.status)
        assertFalse(p.todayOnTrack)
    }

    @Test fun `multi day challenge counts passed days`() {
        val p = eval("week_warrior", today.minusDays(3), emptyMap())
        assertEquals(ChallengeStatus.ACTIVE, p.status)
        assertEquals(3, p.daysDone)
        assertEquals(7, p.totalDays)
    }

    @Test fun `a failed past day ends the challenge`() {
        val start = today.minusDays(4)
        val over = DaySummary(limit + 1)
        val p = eval("week_warrior", start, mapOf(start.plusDays(2) to over))
        assertEquals(ChallengeStatus.FAILED, p.status)
        assertEquals(2, p.daysDone)
    }

    @Test fun `hour based rules look at the right part of the day`() {
        val nightOwl = ChallengeCatalog.byId("night_owl")!!.rule
        assertTrue(nightOwl.passes(summary(21, 21), limit))
        assertFalse(nightOwl.passes(summary(9, 23), limit))

        val morning = ChallengeCatalog.byId("morning_clarity")!!.rule
        assertTrue(morning.passes(summary(12, 18), limit))
        assertFalse(morning.passes(summary(11), limit))
    }

    @Test fun `half limit rule scales with the daily limit`() {
        val rule = DayRule.MaxFractionOfLimit(0.5f)
        assertTrue(rule.passes(DaySummary(25), 50))
        assertFalse(rule.passes(DaySummary(26), 50))
        assertTrue(rule.passes(DaySummary(50), 100))
    }

    @Test fun `badges unlock at milestones`() {
        val badges = BadgeCalculator.compute(bestStreak = 7, goalDays = 1, challengesCompleted = 0).associateBy { it.id }
        assertTrue(badges.getValue("first_step").unlocked)
        assertTrue(badges.getValue("spark").unlocked)
        assertTrue(badges.getValue("week").unlocked)
        assertFalse(badges.getValue("fortnight").unlocked)
        assertFalse(badges.getValue("challenger").unlocked)
    }

    @Test fun `catalog ids are unique`() {
        val ids = ChallengeCatalog.all.map { it.id }
        assertEquals(ids.size, ids.toSet().size)
    }
}
