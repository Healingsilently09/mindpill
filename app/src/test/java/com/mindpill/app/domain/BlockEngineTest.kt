package com.mindpill.app.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.ZonedDateTime

class BlockEngineTest {
    private val zone = ZoneOffset.UTC
    private fun at(day: Int, hour: Int, minute: Int = 0) = ZonedDateTime.of(2026, 11, day, hour, minute, 0, 0, zone)
    private val monNoon = at(23, 12)
    private val minute = 60_000L

    @Test fun `open by default under the limit`() {
        val d = BlockEngine.evaluate(BlockConfig(), monNoon, Platform.INSTAGRAM, todayCount = 10)
        assertFalse(d.blocked)
        assertNull(d.reason)
    }

    @Test fun `manual lock wins over everything`() {
        val d = BlockEngine.evaluate(BlockConfig(manualLock = true, nightLockEnabled = true), at(23, 23, 30), Platform.INSTAGRAM, 0)
        assertEquals(BlockReason.MANUAL, d.reason)
    }

    @Test fun `night lock blocks during curfew until the morning`() {
        val config = BlockConfig(nightLockEnabled = true, nightWindow = TimeWindow.of(23, 0, 7, 0))
        val d = BlockEngine.evaluate(config, at(23, 23, 30), Platform.INSTAGRAM, 0)
        assertTrue(d.blocked)
        assertEquals(BlockReason.NIGHT, d.reason)
        assertEquals(LocalDateTime.of(2026, 11, 24, 7, 0), d.until)

        assertFalse(BlockEngine.evaluate(config, at(24, 7, 0), Platform.INSTAGRAM, 0).blocked)
        assertFalse(BlockEngine.evaluate(config.copy(nightLockEnabled = false), at(23, 23, 30), Platform.INSTAGRAM, 0).blocked)
    }

    @Test fun `at my limit locks once the cap is reached until midnight`() {
        val config = BlockConfig(instagramLimit = 50, atLimitEnabled = true)
        assertFalse(BlockEngine.evaluate(config, monNoon, Platform.INSTAGRAM, 49).blocked)
        val d = BlockEngine.evaluate(config, monNoon, Platform.INSTAGRAM, 50)
        assertEquals(BlockReason.LIMIT, d.reason)
        assertEquals(LocalDateTime.of(2026, 11, 24, 0, 0), d.until)
        assertFalse(BlockEngine.evaluate(config.copy(atLimitEnabled = false), monNoon, Platform.INSTAGRAM, 80).blocked)
    }

    @Test fun `active schedule blocks with its name`() {
        val study = Schedule(1, "Exam prep", TimeWindow.of(9, 0, 13, 0), setOf(DayOfWeek.MONDAY))
        val d = BlockEngine.evaluate(BlockConfig(schedules = listOf(study)), monNoon, Platform.INSTAGRAM, 0)
        assertEquals(BlockReason.SCHEDULE, d.reason)
        assertEquals("Exam prep", d.detail)
        assertEquals(LocalDateTime.of(2026, 11, 23, 13, 0), d.until)
        assertFalse(BlockEngine.evaluate(BlockConfig(schedules = listOf(study)), at(24, 12), Platform.INSTAGRAM, 0).blocked)
    }

    @Test fun `cooldown blocks after X reels within Y hours`() {
        val now = monNoon.toInstant().toEpochMilli()
        val config = BlockConfig(cooldownEnabled = true, cooldown = CooldownRule(maxReels = 3, perHours = 1))
        val times = listOf(now - 50 * minute, now - 30 * minute, now - 10 * minute)
        val d = BlockEngine.evaluate(config, monNoon, Platform.INSTAGRAM, 3, times)
        assertEquals(BlockReason.COOLDOWN, d.reason)
        assertEquals(LocalDateTime.of(2026, 11, 23, 12, 10), d.until)

        val older = listOf(now - 70 * minute, now - 30 * minute, now - 10 * minute)
        assertFalse(BlockEngine.evaluate(config, monNoon, Platform.INSTAGRAM, 3, older).blocked)
        assertFalse(BlockEngine.evaluate(config.copy(cooldownEnabled = false), monNoon, Platform.INSTAGRAM, 3, times).blocked)
    }

    @Test fun `cooldown unlocks once enough old reels slide out`() {
        val rule = CooldownRule(maxReels = 3, perHours = 2)
        val now = 10 * 3_600_000L
        val times = listOf(now - 100 * minute, now - 90 * minute, now - 60 * minute, now - 20 * minute, now - 5 * minute)
        // Five in the window, limit three: need the three oldest gone, i.e. the 3rd-oldest (-60m) to expire.
        assertEquals(now - 60 * minute + rule.windowMillis, rule.blockedUntil(times, now))
        assertNull(rule.blockedUntil(times.take(2), now))
        assertNull(CooldownRule(0, 1).blockedUntil(times, now))
    }

    @Test fun `night lock takes priority over the daily limit`() {
        val config = BlockConfig(nightLockEnabled = true, instagramLimit = 10)
        assertEquals(BlockReason.NIGHT, BlockEngine.evaluate(config, at(23, 23, 15), Platform.INSTAGRAM, 99).reason)
    }

    @Test fun `instagram and youtube limits are independent`() {
        val config = BlockConfig(instagramLimit = 20, youtubeLimit = 40, atLimitEnabled = true)
        // Instagram at its limit locks Instagram only.
        val ig = BlockEngine.evaluate(config, monNoon, Platform.INSTAGRAM, 20)
        assertEquals(BlockReason.LIMIT, ig.reason)
        assertEquals("20 of 20 Instagram Reels used today", ig.detail)
        // The same number on YouTube is well under its own, separate limit.
        assertFalse(BlockEngine.evaluate(config, monNoon, Platform.YOUTUBE, 20).blocked)
        assertTrue(BlockEngine.evaluate(config, monNoon, Platform.YOUTUBE, 40).blocked)
        assertFalse(BlockEngine.evaluate(config, monNoon, Platform.INSTAGRAM, 19).blocked)
    }

    @Test fun `locks you switch on still cover both feeds`() {
        val config = BlockConfig(manualLock = true, instagramLimit = 99, youtubeLimit = 99)
        Platform.entries.forEach { assertEquals(BlockReason.MANUAL, BlockEngine.evaluate(config, monNoon, it, 0).reason) }
    }

    @Test fun `a study session locks both feeds until it ends`() {
        val until = monNoon.toInstant().toEpochMilli() + 45 * minute
        val config = BlockConfig(studyUntil = until, instagramLimit = 999, youtubeLimit = 999)
        Platform.entries.forEach { p ->
            val d = BlockEngine.evaluate(config, monNoon, p, 0)
            assertEquals(BlockReason.STUDY, d.reason)
            assertEquals(LocalDateTime.of(2026, 11, 23, 12, 45), d.until)
        }
        assertFalse(BlockEngine.evaluate(config, at(23, 12, 46), Platform.INSTAGRAM, 0).blocked)
        // The manual lock still outranks it.
        assertEquals(BlockReason.MANUAL, BlockEngine.evaluate(config.copy(manualLock = true), monNoon, Platform.YOUTUBE, 0).reason)
    }
}
