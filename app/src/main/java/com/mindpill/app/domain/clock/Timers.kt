package com.mindpill.app.domain.clock

enum class TimerStatus { RUNNING, PAUSED, FINISHED }

/**
 * A habit/activity countdown. While RUNNING it is defined by its wall-clock end ([endsAt], epoch
 * ms), so nothing needs to tick in the background; PAUSED keeps the remaining time.
 */
data class HabitTimer(
    val id: Long,
    val label: String,
    val emoji: String,
    val durationMs: Long,
    val status: TimerStatus = TimerStatus.PAUSED,
    val remainingMs: Long = durationMs,
    val endsAt: Long = 0L,
) {
    fun remaining(now: Long): Long = when (status) {
        TimerStatus.RUNNING -> (endsAt - now).coerceAtLeast(0)
        TimerStatus.PAUSED -> remainingMs
        TimerStatus.FINISHED -> 0
    }

    fun progress(now: Long): Float =
        if (durationMs <= 0) 1f else (1f - remaining(now).toFloat() / durationMs).coerceIn(0f, 1f)

    fun start(now: Long): HabitTimer = when (status) {
        TimerStatus.RUNNING -> this
        TimerStatus.FINISHED -> copy(status = TimerStatus.RUNNING, remainingMs = durationMs, endsAt = now + durationMs)
        TimerStatus.PAUSED -> copy(status = TimerStatus.RUNNING, endsAt = now + remainingMs)
    }

    fun pause(now: Long): HabitTimer =
        if (status != TimerStatus.RUNNING) this else copy(status = TimerStatus.PAUSED, remainingMs = remaining(now), endsAt = 0)

    fun reset(): HabitTimer = copy(status = TimerStatus.PAUSED, remainingMs = durationMs, endsAt = 0)

    fun isDue(now: Long): Boolean = status == TimerStatus.RUNNING && now >= endsAt

    fun finish(): HabitTimer = copy(status = TimerStatus.FINISHED, remainingMs = 0, endsAt = 0)
}

/** Operations over the set of concurrent timers. */
object TimerBoard {
    fun anyRunning(timers: List<HabitTimer>): Boolean = timers.any { it.status == TimerStatus.RUNNING }

    /** Wall-clock time of the next timer to finish, or null when nothing runs. */
    fun nextDueAt(timers: List<HabitTimer>): Long? =
        timers.filter { it.status == TimerStatus.RUNNING }.minOfOrNull { it.endsAt }

    /** Marks every due timer finished; returns the updated list and the ones that just finished. */
    fun completeDue(timers: List<HabitTimer>, now: Long): Pair<List<HabitTimer>, List<HabitTimer>> {
        val finished = mutableListOf<HabitTimer>()
        val updated = timers.map { t -> if (t.isDue(now)) t.finish().also(finished::add) else t }
        return updated to finished
    }

    /** "1:05:09", "25:00", "0:07" (rounded up, so a fresh 2-minute timer shows 2:00). */
    fun format(ms: Long): String {
        val total = (ms.coerceAtLeast(0) + 999) / 1000
        val h = total / 3600
        val m = (total % 3600) / 60
        val s = total % 60
        return if (h > 0) "$h:${m.toString().padStart(2, '0')}:${s.toString().padStart(2, '0')}" else "$m:${s.toString().padStart(2, '0')}"
    }
}

data class TimerPreset(val id: String, val label: String, val emoji: String, val minutes: Int) {
    val durationMs: Long get() = minutes * 60_000L
}

object TimerPresets {
    val all: List<TimerPreset> = listOf(
        TimerPreset("teeth", "Teeth Brush", "😁", 2), // widely supported emoji (🪥 needs Android 11+)
        TimerPreset("egg_soft", "Soft Egg", "🥚", 6),
        TimerPreset("egg_medium", "Medium Egg", "🥚", 8),
        TimerPreset("egg_hard", "Hard Egg", "🥚", 10),
        TimerPreset("face_mask", "Face Mask", "🧖", 15),
        TimerPreset("nap", "Nap", "😴", 20),
        TimerPreset("study_25", "Study", "📚", 25),
        TimerPreset("exercise", "Exercise", "🏃", 30),
        TimerPreset("study_45", "Deep Study", "🧠", 45),
    )

    const val MAX_CUSTOM_MINUTES = 24 * 60
}
