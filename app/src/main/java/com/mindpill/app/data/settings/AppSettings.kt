package com.mindpill.app.data.settings

import com.mindpill.app.domain.BlockConfig
import com.mindpill.app.domain.CooldownRule
import com.mindpill.app.domain.Platform
import com.mindpill.app.domain.Schedule
import com.mindpill.app.domain.TimeWindow

/** App appearance. SYSTEM follows the phone's dark-theme setting. */
enum class ThemeMode(val label: String) {
    SYSTEM("System"),
    DAY("Day"),
    NIGHT("Night"),
    ;

    fun isDark(systemDark: Boolean): Boolean = when (this) {
        SYSTEM -> systemDark
        DAY -> false
        NIGHT -> true
    }
}

/**
 * Where live activities (habit timers, Calm audio) appear, so exactly one island shows:
 *  - NATIVE ("System"): the phone's own surfaces only: Android 16 Live Updates for timers, and
 *    for Calm a full media session (title, MindPill artwork, playing/paused state, a seekable
 *    loop position, Play/Pause, Previous/Next, Stop), which system media controls and OEM islands
 *    such as Samsung's Now Bar, Xiaomi's HyperIsland, OPPO/OnePlus/Realme Fluid Cloud or vivo's
 *    Origin Island draw natively. No MindPill overlay.
 *  - OVERLAY: MindPill's own top-centre capsule, with the same controls and scrub bar when
 *    expanded; plain ongoing notifications, so an OEM island doesn't show the same thing twice.
 *  - OFF: neither; plain notifications only.
 */
enum class IslandMode(val label: String) {
    NATIVE("System"),
    OVERLAY("Overlay"),
    OFF("Off"),
    ;

    companion object {
        /** Android 16+ has Live Updates built in; older versions get MindPill's overlay. */
        fun defaultFor(sdk: Int): IslandMode = if (sdk >= 36) NATIVE else OVERLAY
    }
}

/** Floating pill height (brain icon size). Compact so it never covers Reels/Shorts controls. */
enum class PillSize(val label: String, val dp: Int) {
    SMALL("Small", 26),
    MEDIUM("Medium", 34),
    LARGE("Large", 44),
}

@androidx.compose.runtime.Immutable
data class AppSettings(
    /** Daily Instagram Reels limit, counted and enforced on its own. */
    val instagramLimit: Int = 50,
    /** Daily YouTube Shorts limit, counted and enforced on its own. */
    val youtubeLimit: Int = 50,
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
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    /** Deep-dive limit: daily minutes of long-form video (regular YouTube), separate from the Reels/Shorts count. */
    val longVideoLimitEnabled: Boolean = false,
    val longVideoLimitMinutes: Int = 60,
    /** Salted PBKDF2 hash of the optional Settings & Lock PIN or password (see PinHasher); null = none. */
    val lockPinHash: String? = null,
    val firstUseEpochDay: Long = -1,
    /** Glass material: 0 = clear (see-through) … 1 = frosted (dense). 0.5 is the default look. */
    val glassTranslucency: Float = DEFAULT_GLASS,
    /** How running timers and Calm audio show as a live activity (see [IslandMode]). */
    val islandMode: IslandMode = IslandMode.OVERLAY,
) {
    fun limitFor(platform: Platform): Int = when (platform) {
        Platform.INSTAGRAM -> instagramLimit
        Platform.YOUTUBE -> youtubeLimit
    }

    /** Both short-video budgets together: the daily goal behind streaks and challenges. */
    val combinedLimit: Int get() = instagramLimit + youtubeLimit

    val nightWindow: TimeWindow get() = TimeWindow(nightStartMinute, nightEndMinute)

    fun blockConfig(schedules: List<Schedule>) = BlockConfig(
        manualLock = manualLock,
        nightLockEnabled = nightLockEnabled,
        nightWindow = nightWindow,
        atLimitEnabled = atLimitEnabled,
        instagramLimit = instagramLimit,
        youtubeLimit = youtubeLimit,
        cooldownEnabled = cooldownEnabled,
        cooldown = CooldownRule(cooldownReels, cooldownHours),
        schedules = schedules,
    )

    companion object {
        const val DEFAULT_GLASS = 0.5f
        const val MIN_LIMIT = 1
        const val MAX_LIMIT = 999

        const val MIN_LONG_MINUTES = 5
        const val MAX_LONG_MINUTES = 600
        val LONG_PRESETS = listOf(15, 30, 45, 60, 90, 120, 180)

        /** Quick picks offered next to the custom input. */
        val LIMIT_PRESETS = listOf(10, 20, 30, 50, 75, 100, 150, 200)

        /** Parses a user-typed daily limit; null unless it is a whole number from [MIN_LIMIT] to [MAX_LIMIT]. */
        fun parseDailyLimit(raw: String): Int? {
            val text = raw.trim()
            if (text.isEmpty() || !text.all(Char::isDigit)) return null
            return text.toIntOrNull()?.takeIf { it in MIN_LIMIT..MAX_LIMIT }
        }
    }
}
