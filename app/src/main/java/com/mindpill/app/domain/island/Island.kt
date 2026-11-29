package com.mindpill.app.domain.island

import com.mindpill.app.domain.clock.HabitTimer
import com.mindpill.app.domain.clock.TimerBoard
import com.mindpill.app.domain.clock.TimerStatus

/** One live activity the Dynamic Island can show. */
sealed interface IslandActivity {
    /** A habit timer or focus session counting down (or paused). [others] = how many more run. */
    data class Timer(val timer: HabitTimer, val others: Int) : IslandActivity

    /** Focus & Calm audio: the mix's name and whether it's playing. */
    data class Audio(val title: String, val emoji: String, val playing: Boolean) : IslandActivity
}

/** What the island shows right now: a primary activity and, optionally, a secondary one. */
data class IslandModel(val primary: IslandActivity, val secondary: IslandActivity? = null)

/**
 * Decides what the Dynamic Island shows. Pure logic, so it is unit-tested:
 *  - nothing at all when the island is switched off, MindPill itself is on screen, or nothing
 *    is active (it auto-hides);
 *  - a running timer beats a paused one; the timer ending soonest leads;
 *  - timers lead over audio, which then rides along as the secondary activity.
 */
object IslandPolicy {
    fun model(
        enabled: Boolean,
        appInForeground: Boolean,
        timers: List<HabitTimer>,
        audio: IslandActivity.Audio?,
    ): IslandModel? {
        if (!enabled || appInForeground) return null
        val live = timers.filter { it.status == TimerStatus.RUNNING || it.status == TimerStatus.PAUSED }
        val lead = live.filter { it.status == TimerStatus.RUNNING }.minByOrNull { it.endsAt }
            ?: live.minByOrNull { it.remainingMs }
        val timer = lead?.let { IslandActivity.Timer(it, live.size - 1) }
        return when {
            timer != null -> IslandModel(timer, audio)
            audio != null -> IslandModel(audio)
            else -> null
        }
    }

    /** Compact text for a timer: "12:34" while running, "Paused 12:34" when paused. */
    fun timerText(t: HabitTimer, now: Long): String {
        val left = TimerBoard.format(t.remaining(now))
        return if (t.status == TimerStatus.PAUSED) "Paused $left" else left
    }

    /** Whether the island must refresh every second (a visible running countdown). */
    fun needsTicks(model: IslandModel?): Boolean =
        (model?.primary as? IslandActivity.Timer)?.timer?.status == TimerStatus.RUNNING
}

/** A screen rectangle in pixels (plain ints, so placement is testable without Android). */
data class ScreenBox(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    fun overlapsX(l: Int, r: Int) = left < r && l < right
    fun overlapsY(t: Int, b: Int) = top < b && t < bottom
}

/**
 * Where the overlay capsule goes so it never covers anything: below the status bar *and* any
 * top display cutout (punch-hole or notch, whichever reaches lower on this phone), centred, and
 * pushed below the Reels/Shorts Brain Pill if the pill sits where the capsule would be.
 */
object IslandPlacement {
    fun top(
        screenWidth: Int,
        statusBarBottom: Int,
        topCutouts: List<ScreenBox>,
        islandWidth: Int,
        islandHeight: Int,
        gap: Int,
        pill: ScreenBox?,
        cutoutPadding: Int = 0,
    ): Int {
        // Extra breathing room under a camera cutout: some phones draw a ring or glow around it.
        val cutoutBottom = topCutouts.maxOfOrNull { it.bottom + cutoutPadding } ?: 0
        var y = maxOf(statusBarBottom, cutoutBottom) + gap
        val left = (screenWidth - islandWidth) / 2
        val right = left + islandWidth
        if (pill != null && pill.overlapsX(left - gap, right + gap) && pill.overlapsY(y - gap, y + islandHeight + gap)) {
            y = pill.bottom + gap
        }
        return y
    }
}
