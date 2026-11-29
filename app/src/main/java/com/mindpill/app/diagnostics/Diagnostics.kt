package com.mindpill.app.diagnostics

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * What the counter saw and decided, for the Diagnostics report in Settings: event kinds, list
 * view ids and classes, item positions and the verdict. Never any caption, title or other text
 * from the screen. Kept in memory only (a small ring), and shared only if you copy the report.
 */
object CountingLog {
    private const val SIZE = 80
    private val lines = ArrayDeque<String>(SIZE)
    private val time = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)

    @Synchronized
    fun add(line: String) {
        if (lines.size == SIZE) lines.removeFirst()
        lines.addLast("${time.format(Date())} $line")
    }

    @Synchronized
    fun snapshot(): List<String> = lines.toList()

    @Synchronized
    fun clear() = lines.clear()
}

/**
 * Smoothness per screen, measured on the phone itself from Android's own frame timings: how
 * many frames each screen drew and how many missed their display deadline (janky), at whatever
 * refresh rate the phone runs (60 to 185 Hz). In memory only, for the Diagnostics report.
 */
object FrameStats {
    private class Counter(var frames: Long = 0, var janky: Long = 0, var worstMs: Long = 0)

    @Volatile var screen: String = "Starting"
    @Volatile var refreshHz: Float = 60f
    private val perScreen = LinkedHashMap<String, Counter>()

    @Synchronized
    fun record(durationNs: Long, deadlineNs: Long) {
        val c = perScreen.getOrPut(screen) { Counter() }
        c.frames++
        if (durationNs > deadlineNs) c.janky++
        c.worstMs = maxOf(c.worstMs, durationNs / 1_000_000)
    }

    @Synchronized
    fun report(): List<String> = perScreen.map { (name, c) ->
        val pct = if (c.frames == 0L) 0.0 else c.janky * 100.0 / c.frames
        String.format(Locale.US, "%-14s %6d frames  %5.1f%% janky  worst %d ms", name, c.frames, pct, c.worstMs)
    }

    @Synchronized
    fun clear() = perScreen.clear()
}
