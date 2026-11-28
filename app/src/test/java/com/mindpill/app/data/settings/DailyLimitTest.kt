package com.mindpill.app.data.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DailyLimitTest {

    @Test fun `accepts any whole number in range`() {
        assertEquals(1, AppSettings.parseDailyLimit("1"))
        assertEquals(37, AppSettings.parseDailyLimit("37"))
        assertEquals(999, AppSettings.parseDailyLimit("999"))
        assertEquals(120, AppSettings.parseDailyLimit("  120 "))
        assertEquals(7, AppSettings.parseDailyLimit("007"))
    }

    @Test fun `rejects out of range or non numeric input`() {
        listOf("", "   ", "0", "1000", "-5", "+5", "12.5", "1,000", "abc", "5a").forEach {
            assertNull("accepted '$it'", AppSettings.parseDailyLimit(it))
        }
    }

    @Test fun `presets and default fall inside the allowed range`() {
        val range = AppSettings.MIN_LIMIT..AppSettings.MAX_LIMIT
        assertTrue(AppSettings().instagramLimit in range)
        assertTrue(AppSettings().youtubeLimit in range)
        AppSettings.LIMIT_PRESETS.forEach { assertTrue("$it out of range", it in range) }
    }

    @Test fun `pill sizes are compact, ordered, and default to medium`() {
        assertEquals(listOf(26, 34, 44), PillSize.entries.map { it.dp })
        assertEquals(PillSize.MEDIUM, AppSettings().pillSize)
        assertTrue(PillSize.entries.all { it.dp <= 44 })
    }

    @Test fun `each platform has its own limit and the goal combines them`() {
        val s = AppSettings(instagramLimit = 15, youtubeLimit = 35)
        assertEquals(15, s.limitFor(com.mindpill.app.domain.Platform.INSTAGRAM))
        assertEquals(35, s.limitFor(com.mindpill.app.domain.Platform.YOUTUBE))
        assertEquals(50, s.combinedLimit)
        val config = s.blockConfig(emptyList())
        assertEquals(15, config.instagramLimit)
        assertEquals(35, config.youtubeLimit)
    }

    @Test fun `glass translucency defaults to the balanced middle`() {
        assertEquals(AppSettings.DEFAULT_GLASS, AppSettings().glassTranslucency, 0f)
        assertEquals(IslandMode.OVERLAY, AppSettings().islandMode)
        assertEquals(IslandMode.NATIVE, IslandMode.defaultFor(36))
        assertEquals(IslandMode.OVERLAY, IslandMode.defaultFor(34))
    }
}
