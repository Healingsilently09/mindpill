package com.mindpill.app.domain

/** The Brain Mascot's moods, ordered from fresh to overloaded. */
enum class BrainMood(val label: String, val message: String) {
    HAPPY("Happy", "Your brain feels fresh and light."),
    FOCUSED("Focused", "Past halfway. Stay intentional."),
    WORRIED("Worried", "Close to your limit. Maybe take a break?"),
    DIZZY("Dizzy", "Limit reached. Time to rest your mind."),
}

/** Traffic-light status used for colours across the app and widget. */
enum class UsageStatus { GOOD, CAUTION, OVER }

/** Floating-pill counter alert: stays neutral until 80% of the limit, warns until 100%, then alarms. */
enum class PillAlert { NORMAL, CAUTION, OVER }

object MoodCalculator {
    const val FOCUSED_AT = 0.5f
    const val WORRIED_AT = 0.8f
    const val DIZZY_AT = 1.0f

    /** Fraction of the daily limit used. A non-positive limit counts as fully used. */
    fun fraction(count: Int, limit: Int): Float {
        if (limit <= 0) return if (count <= 0) 0f else 1f
        return (count.coerceAtLeast(0).toFloat() / limit)
    }

    fun moodForFraction(fraction: Float): BrainMood = when {
        fraction < FOCUSED_AT -> BrainMood.HAPPY
        fraction < WORRIED_AT -> BrainMood.FOCUSED
        fraction < DIZZY_AT -> BrainMood.WORRIED
        else -> BrainMood.DIZZY
    }

    fun moodFor(count: Int, limit: Int): BrainMood = moodForFraction(fraction(count, limit))

    fun statusFor(mood: BrainMood): UsageStatus = when (mood) {
        BrainMood.HAPPY -> UsageStatus.GOOD
        BrainMood.FOCUSED, BrainMood.WORRIED -> UsageStatus.CAUTION
        BrainMood.DIZZY -> UsageStatus.OVER
    }

    fun statusFor(count: Int, limit: Int): UsageStatus = statusFor(moodFor(count, limit))

    fun remaining(count: Int, limit: Int): Int = (limit - count).coerceAtLeast(0)

    fun pillAlert(count: Int, limit: Int): PillAlert {
        val f = fraction(count, limit)
        return when {
            f >= DIZZY_AT -> PillAlert.OVER
            f >= WORRIED_AT -> PillAlert.CAUTION
            else -> PillAlert.NORMAL
        }
    }
}
