package com.mindpill.app.domain

import org.junit.Assert.assertEquals
import org.junit.Test

class MoodCalculatorTest {

    @Test fun `mood follows share of daily limit`() {
        assertEquals(BrainMood.HAPPY, MoodCalculator.moodFor(0, 50))
        assertEquals(BrainMood.HAPPY, MoodCalculator.moodFor(24, 50))
        assertEquals(BrainMood.FOCUSED, MoodCalculator.moodFor(25, 50))
        assertEquals(BrainMood.FOCUSED, MoodCalculator.moodFor(39, 50))
        assertEquals(BrainMood.WORRIED, MoodCalculator.moodFor(40, 50))
        assertEquals(BrainMood.WORRIED, MoodCalculator.moodFor(49, 50))
        assertEquals(BrainMood.DIZZY, MoodCalculator.moodFor(50, 50))
        assertEquals(BrainMood.DIZZY, MoodCalculator.moodFor(120, 50))
    }

    @Test fun `status colours map from mood`() {
        assertEquals(UsageStatus.GOOD, MoodCalculator.statusFor(BrainMood.HAPPY))
        assertEquals(UsageStatus.CAUTION, MoodCalculator.statusFor(BrainMood.FOCUSED))
        assertEquals(UsageStatus.CAUTION, MoodCalculator.statusFor(BrainMood.WORRIED))
        assertEquals(UsageStatus.OVER, MoodCalculator.statusFor(BrainMood.DIZZY))
    }

    @Test fun `remaining never goes negative`() {
        assertEquals(40, MoodCalculator.remaining(10, 50))
        assertEquals(0, MoodCalculator.remaining(50, 50))
        assertEquals(0, MoodCalculator.remaining(75, 50))
    }

    @Test fun `zero limit is treated as fully used once anything is watched`() {
        assertEquals(0f, MoodCalculator.fraction(0, 0), 0f)
        assertEquals(BrainMood.DIZZY, MoodCalculator.moodFor(1, 0))
    }

    @Test fun `pill counter stays neutral until 80 percent then warns and alarms`() {
        assertEquals(PillAlert.NORMAL, MoodCalculator.pillAlert(0, 50))
        assertEquals(PillAlert.NORMAL, MoodCalculator.pillAlert(39, 50))
        assertEquals(PillAlert.CAUTION, MoodCalculator.pillAlert(40, 50))
        assertEquals(PillAlert.CAUTION, MoodCalculator.pillAlert(49, 50))
        assertEquals(PillAlert.OVER, MoodCalculator.pillAlert(50, 50))
        assertEquals(PillAlert.OVER, MoodCalculator.pillAlert(90, 50))
        assertEquals(PillAlert.OVER, MoodCalculator.pillAlert(1, 0))
    }
}
