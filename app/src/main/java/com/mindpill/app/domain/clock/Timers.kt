package com.mindpill.app.domain.clock

enum class TimerStatus { RUNNING, PAUSED, FINISHED }

/**
 * HABIT: an everyday countdown (eggs, teeth, a nap). STUDY: a Study Mode session, which also
 * locks Reels & Shorts and pauses counting until it ends; it can't be paused (a pause would be an
 * easy way out of the lock), only ended from the Study tab, through Strict Lock when that's on.
 */
enum class TimerKind { HABIT, STUDY }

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
    val kind: TimerKind = TimerKind.HABIT,
) {
    val isStudy: Boolean get() = kind == TimerKind.STUDY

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
        if (status != TimerStatus.RUNNING || isStudy) this else copy(status = TimerStatus.PAUSED, remainingMs = remaining(now), endsAt = 0)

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

    /** End time of the running Study Mode session, or null when none runs at [now]. */
    fun studyEndsAt(timers: List<HabitTimer>, now: Long): Long? =
        timers.filter { it.isStudy && it.status == TimerStatus.RUNNING && it.endsAt > now }.maxOfOrNull { it.endsAt }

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

/**
 * Plain-text form of the timer list, so timers survive the app being closed or killed (a running
 * timer is just its end time, so it keeps counting correctly while the app is gone).
 */
object TimerCodec {
    private val b64e = java.util.Base64.getUrlEncoder().withoutPadding()
    private val b64d = java.util.Base64.getUrlDecoder()

    fun encode(timers: List<HabitTimer>): String = timers.joinToString("\n") { t ->
        listOf(
            t.id.toString(), b64e.encodeToString(t.label.toByteArray()), b64e.encodeToString(t.emoji.toByteArray()),
            t.durationMs.toString(), t.status.name, t.remainingMs.toString(), t.endsAt.toString(), t.kind.name,
        ).joinToString(",")
    }

    /** Bad lines are skipped. */
    fun decode(text: String): List<HabitTimer> = text.lineSequence().filter { it.isNotBlank() }.mapNotNull { line ->
        runCatching {
            val f = line.split(",")
            HabitTimer(
                id = f[0].toLong(),
                label = String(b64d.decode(f[1])),
                emoji = String(b64d.decode(f[2])),
                durationMs = f[3].toLong(),
                status = TimerStatus.valueOf(f[4]),
                remainingMs = f[5].toLong(),
                endsAt = f[6].toLong(),
                // Saved before Study Mode existed: an everyday timer.
                kind = f.getOrNull(7)?.let { runCatching { TimerKind.valueOf(it) }.getOrNull() } ?: TimerKind.HABIT,
            )
        }.getOrNull()
    }.toList()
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
        TimerPreset("exercise", "Exercise", "🏃", 30),
    )

    const val MAX_CUSTOM_MINUTES = 24 * 60
}

/**
 * Study Mode session lengths. Study timers used to sit among the Clock's everyday presets; they
 * live here now, as sessions that lock the feeds.
 */
object StudyPresets {
    data class Preset(val label: String, val emoji: String, val minutes: Int)

    val all: List<Preset> = listOf(
        Preset("Pomodoro", "🍅", 25),
        Preset("Study", "📚", 45),
        Preset("Deep Study", "🧠", 60),
        Preset("Marathon", "🏔️", 90),
    )

    const val MIN_MINUTES = 5
    const val MAX_MINUTES = 4 * 60
}

/** One study session in the log: the day it ended on and the minutes actually studied. */
data class StudyEntry(val epochDay: Long, val minutes: Int)

/** Study totals for the Study tab. */
object StudyStats {
    fun minutesOn(log: List<StudyEntry>, epochDay: Long): Int = log.filter { it.epochDay == epochDay }.sumOf { it.minutes }
    fun sessionsOn(log: List<StudyEntry>, epochDay: Long): Int = log.count { it.epochDay == epochDay && it.minutes > 0 }
    fun minutesInLast(log: List<StudyEntry>, today: Long, days: Int): Int = log.filter { it.epochDay in (today - days + 1)..today }.sumOf { it.minutes }

    /** Consecutive days, ending today (or yesterday, if today has none yet), with any study. */
    fun streak(log: List<StudyEntry>, today: Long): Int {
        val days = log.filter { it.minutes > 0 }.map { it.epochDay }.toSet()
        var d = if (today in days) today else today - 1
        var n = 0
        while (d in days) {
            n++
            d--
        }
        return n
    }

    fun encode(log: List<StudyEntry>): String = log.joinToString(";") { "${it.epochDay}:${it.minutes}" }
    fun decode(text: String): List<StudyEntry> = text.split(";").mapNotNull { part ->
        val f = part.split(":")
        if (f.size != 2) null else runCatching { StudyEntry(f[0].toLong(), f[1].toInt()) }.getOrNull()
    }
}
