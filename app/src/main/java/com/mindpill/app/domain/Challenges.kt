package com.mindpill.app.domain

import java.time.LocalDate
import java.time.temporal.ChronoUnit

/** A condition a single day must satisfy. All rules are monotonic: once broken, a day stays broken. */
sealed interface DayRule {
    fun passes(day: DaySummary, dailyLimit: Int): Boolean

    data class MaxReels(val max: Int) : DayRule {
        override fun passes(day: DaySummary, dailyLimit: Int) = day.total <= max
    }

    data class MaxFractionOfLimit(val fraction: Float) : DayRule {
        override fun passes(day: DaySummary, dailyLimit: Int) = day.total <= (dailyLimit * fraction).toInt()
    }

    data class NoneBeforeHour(val hour: Int) : DayRule {
        override fun passes(day: DaySummary, dailyLimit: Int) = day.countBeforeHour(hour) == 0
    }

    data class NoneFromHour(val hour: Int) : DayRule {
        override fun passes(day: DaySummary, dailyLimit: Int) = day.countFromHour(hour) == 0
    }

    data object WithinLimit : DayRule {
        override fun passes(day: DaySummary, dailyLimit: Int) = day.total <= dailyLimit
    }
}

data class Challenge(
    val id: String,
    val title: String,
    val description: String,
    val emoji: String,
    val days: Int,
    val rule: DayRule,
)

object ChallengeCatalog {
    val all: List<Challenge> = listOf(
        Challenge("cold_turkey", "Cold Turkey", "Zero Reels or Shorts for one full day.", "🧊", 1, DayRule.MaxReels(0)),
        Challenge("morning_clarity", "Morning Clarity", "No reels before noon for 3 days.", "🌅", 3, DayRule.NoneBeforeHour(12)),
        Challenge("half_hero", "Half-Limit Hero", "Stay at or under half your daily limit for 3 days.", "🛡️", 3, DayRule.MaxFractionOfLimit(0.5f)),
        Challenge("night_owl", "Night Owl Detox", "No reels after 10 PM for 5 days.", "🦉", 5, DayRule.NoneFromHour(22)),
        Challenge("twenty_cap", "Twenty Cap", "20 reels or fewer each day for 5 days.", "🎯", 5, DayRule.MaxReels(20)),
        Challenge("week_warrior", "Week Warrior", "Stay within your daily limit for 7 days straight.", "⚔️", 7, DayRule.WithinLimit),
        Challenge("monk_mode", "Monk Mode", "10 reels or fewer each day for 14 days.", "🧘", 14, DayRule.MaxReels(10)),
    )

    fun byId(id: String): Challenge? = all.firstOrNull { it.id == id }
}

enum class ChallengeStatus { ACTIVE, COMPLETED, FAILED }

data class ChallengeProgress(
    val status: ChallengeStatus,
    val daysDone: Int,
    val totalDays: Int,
    val todayOnTrack: Boolean,
) {
    val fraction: Float get() = if (totalDays == 0) 1f else daysDone.toFloat() / totalDays
}

object ChallengeEvaluator {

    /**
     * Evaluates a challenge started on [startDay]. Each full day from the start must pass the rule;
     * the challenge completes once [Challenge.days] days have passed, and fails as soon as any day
     * (including today) breaks the rule.
     */
    fun evaluate(
        challenge: Challenge,
        startDay: LocalDate,
        today: LocalDate,
        dailyLimit: Int,
        summaryFor: (LocalDate) -> DaySummary,
    ): ChallengeProgress {
        var done = 0
        var day = startDay
        while (day.isBefore(today) && done < challenge.days) {
            if (!challenge.rule.passes(summaryFor(day), dailyLimit)) {
                return ChallengeProgress(ChallengeStatus.FAILED, done, challenge.days, todayOnTrack = false)
            }
            done++
            day = day.plusDays(1)
        }
        if (done >= challenge.days) {
            return ChallengeProgress(ChallengeStatus.COMPLETED, challenge.days, challenge.days, todayOnTrack = true)
        }
        val todayOk = today.isBefore(startDay) || challenge.rule.passes(summaryFor(today), dailyLimit)
        val status = if (todayOk) ChallengeStatus.ACTIVE else ChallengeStatus.FAILED
        return ChallengeProgress(status, done, challenge.days, todayOk)
    }

    fun daysElapsed(startDay: LocalDate, today: LocalDate): Long = ChronoUnit.DAYS.between(startDay, today)
}

data class Badge(
    val id: String,
    val title: String,
    val description: String,
    val emoji: String,
    val unlocked: Boolean,
)

object BadgeCalculator {
    fun compute(bestStreak: Int, goalDays: Int, challengesCompleted: Int): List<Badge> = listOf(
        Badge("first_step", "First Step", "Finish your first day within the limit", "🌱", goalDays >= 1),
        Badge("spark", "Spark", "Reach a 3-day streak", "✨", bestStreak >= 3),
        Badge("week", "Steady Week", "Reach a 7-day streak", "🔥", bestStreak >= 7),
        Badge("fortnight", "Fortnight Focus", "Reach a 14-day streak", "💎", bestStreak >= 14),
        Badge("monk", "Monthly Monk", "Reach a 30-day streak", "🧘", bestStreak >= 30),
        Badge("challenger", "Challenger", "Complete your first challenge", "🏅", challengesCompleted >= 1),
        Badge("champion", "Champion", "Complete 5 challenges", "🏆", challengesCompleted >= 5),
        Badge("fifty", "Half-Century", "Collect 50 goal days", "👑", goalDays >= 50),
    )
}
