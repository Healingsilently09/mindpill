package com.mindpill.app.data.settings

import com.mindpill.app.domain.BlockConfig
import com.mindpill.app.domain.CooldownRule
import com.mindpill.app.domain.Schedule
import com.mindpill.app.domain.TimeWindow

enum class PillSize(val label: String, val dp: Int) {
    SMALL("Small", 40),
    MEDIUM("Medium", 52),
    LARGE("Large", 66),
}

data class AppSettings(
    val dailyLimit: Int = 50,
    val pillEnabled: Boolean = true,
    val pillSize: PillSize = PillSize.MEDIUM,
    val manualLock: Boolean = false,
    val nightLockEnabled: Boolean = false,
    val nightStartMinute: Int = 23 * 60,
    val nightEndMinute: Int = 7 * 60,
    val atLimitEnabled: Boolean = true,
    val cooldownEnabled: Boolean = false,
    val cooldownReels: Int = 10,
    val cooldownHours: Int = 1,
    val strictLock: Boolean = false,
    val shieldEnabled: Boolean = true,
    val shieldStrict: Boolean = false,
    val shieldKeywords: Set<String> = emptySet(),
    val shieldDomains: Set<String> = emptySet(),
    val onboardingDone: Boolean = false,
    val firstUseEpochDay: Long = -1,
) {
    val nightWindow: TimeWindow get() = TimeWindow(nightStartMinute, nightEndMinute)

    fun blockConfig(schedules: List<Schedule>) = BlockConfig(
        manualLock = manualLock,
        nightLockEnabled = nightLockEnabled,
        nightWindow = nightWindow,
        atLimitEnabled = atLimitEnabled,
        dailyLimit = dailyLimit,
        cooldownEnabled = cooldownEnabled,
        cooldown = CooldownRule(cooldownReels, cooldownHours),
        schedules = schedules,
    )

    companion object {
        const val MIN_LIMIT = 5
        const val MAX_LIMIT = 300
    }
}
