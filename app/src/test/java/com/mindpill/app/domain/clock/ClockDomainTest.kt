package com.mindpill.app.domain.clock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import kotlin.random.Random

class AlarmMathTest {
    private val utc = ZoneOffset.UTC
    // 2026-11-27 is a Friday.
    private fun fri(h: Int, m: Int = 0) = ZonedDateTime.of(2026, 11, 27, h, m, 0, 0, utc)
    private fun on(day: Int, h: Int, m: Int = 0, zone: ZoneId = utc) = ZonedDateTime.of(2026, 11, day, h, m, 0, 0, zone)

    @Test fun `once rings later today or tomorrow`() {
        assertEquals(on(27, 22, 30), AlarmMath.nextTrigger(22, 30, emptySet(), fri(21)))
        assertEquals(on(28, 7, 0), AlarmMath.nextTrigger(7, 0, emptySet(), fri(9)))
    }

    @Test fun `the current minute rolls to the next occurrence`() {
        assertEquals(on(28, 7, 0), AlarmMath.nextTrigger(7, 0, emptySet(), fri(7)))
    }

    @Test fun `weekdays skip the weekend`() {
        assertEquals(on(30, 6, 45), AlarmMath.nextTrigger(6, 45, AlarmMath.WEEKDAYS, fri(8)))   // Fri after -> Mon
        assertEquals(on(27, 9, 0), AlarmMath.nextTrigger(9, 0, AlarmMath.WEEKDAYS, fri(8)))     // still today
    }

    @Test fun `weekends and custom days`() {
        assertEquals(on(28, 10, 0), AlarmMath.nextTrigger(10, 0, AlarmMath.WEEKENDS, fri(23)))
        val wedOnly = setOf(DayOfWeek.WEDNESDAY)
        assertEquals(ZonedDateTime.of(2026, 12, 2, 7, 0, 0, 0, utc), AlarmMath.nextTrigger(7, 0, wedOnly, fri(8)))
        // Same weekday, already past: a full week later.
        assertEquals(ZonedDateTime.of(2026, 12, 4, 7, 0, 0, 0, utc), AlarmMath.nextTrigger(7, 0, setOf(DayOfWeek.FRIDAY), fri(8)))
    }

    @Test fun `DST gap shifts to the valid wall time`() {
        val ny = ZoneId.of("America/New_York")
        val before = ZonedDateTime.of(2026, 3, 8, 1, 0, 0, 0, ny) // spring forward at 02:00 that night
        val ring = AlarmMath.nextTrigger(2, 30, emptySet(), before)
        assertEquals(3, ring.hour)
        assertEquals(30, ring.minute)
        assertEquals(8, ring.dayOfMonth)
    }

    @Test fun `snooze wins, skip moves to the following occurrence, disabled never rings`() {
        val now = fri(6)
        val nowMs = now.toInstant().toEpochMilli()
        val rule = AlarmRule(7, 0, AlarmMath.EVERY_DAY)
        assertEquals(on(27, 7), AlarmMath.nextRing(rule, now))
        val snoozed = rule.copy(snoozedUntil = nowMs + 9 * 60_000)
        assertEquals(now.plusMinutes(9), AlarmMath.nextRing(snoozed, now))
        val expiredSnooze = rule.copy(snoozedUntil = nowMs - 1)
        assertEquals(on(27, 7), AlarmMath.nextRing(expiredSnooze, now))
        val skipped = rule.copy(skipUntil = AlarmMath.skipUntilAfter(on(27, 7)))
        assertEquals(on(28, 7), AlarmMath.nextRing(skipped, now))
        assertNull(AlarmMath.nextRing(rule.copy(enabled = false), now))
    }

    @Test fun `reminder is fifteen minutes early and only in the future`() {
        assertEquals(on(27, 6, 45), AlarmMath.reminderAt(on(27, 7), fri(6)))
        assertNull(AlarmMath.reminderAt(on(27, 7), fri(6, 50)))
    }

    @Test fun `repeat descriptions and day masks`() {
        assertEquals("Once", AlarmMath.describeRepeat(emptySet()))
        assertEquals("Every day", AlarmMath.describeRepeat(AlarmMath.EVERY_DAY))
        assertEquals("Weekdays", AlarmMath.describeRepeat(AlarmMath.WEEKDAYS))
        assertEquals("Weekends", AlarmMath.describeRepeat(AlarmMath.WEEKENDS))
        assertEquals("Mon, Thu", AlarmMath.describeRepeat(setOf(DayOfWeek.THURSDAY, DayOfWeek.MONDAY)))
        val days = setOf(DayOfWeek.MONDAY, DayOfWeek.SUNDAY)
        assertEquals(days, AlarmMath.maskToDays(AlarmMath.daysToMask(days)))
    }

    @Test fun `until label`() {
        assertEquals("Rings in 7h 30m", AlarmMath.untilLabel(fri(0), fri(7, 30)))
        assertEquals("Rings in 45m", AlarmMath.untilLabel(fri(6, 15), fri(7)))
        assertEquals("Rings in 2d 3h", AlarmMath.untilLabel(fri(4), on(29, 7)))
        assertEquals("Rings in less than a minute", AlarmMath.untilLabel(fri(7), fri(7)))
    }
}

class SnoozeAndRampTest {
    @Test fun `snooze limit counts down and stops`() {
        val p = SnoozePolicy(minutes = 9, maxSnoozes = 3)
        assertTrue(p.canSnooze(0))
        assertTrue(p.canSnooze(2))
        assertFalse(p.canSnooze(3))
        assertEquals(1, p.remaining(2))
        assertEquals(0, p.remaining(5))
        assertEquals(1_000 + 9 * 60_000L, p.snoozeUntil(1_000))
    }

    @Test fun `zero snoozes or zero minutes disables snooze`() {
        assertFalse(SnoozePolicy(9, 0).canSnooze(0))
        assertFalse(SnoozePolicy(0, 3).canSnooze(0))
    }

    @Test fun `volume ramps from soft to full and auto-silences`() {
        assertEquals(VolumeRamp.START, VolumeRamp.volumeAt(0, 30_000), 0.0001f)
        assertEquals(1f, VolumeRamp.volumeAt(30_000, 30_000), 0.0001f)
        assertEquals(1f, VolumeRamp.volumeAt(99_000, 30_000), 0.0001f)
        assertTrue(VolumeRamp.volumeAt(15_000, 30_000) in 0.5f..0.6f)
        assertEquals(1f, VolumeRamp.volumeAt(0, 0), 0f) // ramp off
        assertFalse(VolumeRamp.shouldAutoSilence(59_999, 1))
        assertTrue(VolumeRamp.shouldAutoSilence(60_000, 1))
        assertFalse(VolumeRamp.shouldAutoSilence(10 * 60_000, 0))
    }
}

class ChallengeTest {
    @Test fun `scramble is a different arrangement of the same letters`() {
        val r = Random(42)
        Scramble.WORDS.forEach { word ->
            val s = Scramble.scramble(word, r)
            assertTrue("$word -> $s", Scramble.isValidScramble(word, s))
            assertNotEquals(word, s)
        }
    }

    @Test fun `scramble validation rejects wrong letters or unchanged order`() {
        assertTrue(Scramble.isValidScramble("FOCUS", "SUCOF"))
        assertFalse(Scramble.isValidScramble("FOCUS", "FOCUS"))
        assertFalse(Scramble.isValidScramble("FOCUS", "FOCAS"))
        assertFalse(Scramble.isValidScramble("FOCUS", "FOCU"))
    }

    @Test fun `scramble answer check is case and space tolerant`() {
        val p = ScramblePuzzle("FOCUS", "SUCOF".toList())
        assertTrue(p.check(" focus "))
        assertFalse(p.check("FOCSU"))
        // Tiles S,U,C,O,F tapped as F(4) O(3) C(2) U(1) S(0)
        assertEquals("FOCUS", p.attemptFrom(listOf(4, 3, 2, 1, 0)))
        assertTrue(p.check(p.attemptFrom(listOf(4, 3, 2, 1, 0))))
        assertEquals("FOC", p.attemptFrom(listOf(4, 3, 2, 2, 9)))   // repeats and bad indices ignored
    }

    @Test fun `math puzzles have the right answers`() {
        assertEquals(50, MathPuzzle(23, 27, '+').answer)
        assertEquals(19, MathPuzzle(42, 23, '-').answer)
        assertEquals(84, MathPuzzle(7, 12, '×').answer)
        assertTrue(MathPuzzle(7, 12, '×').check(" 84"))
        assertFalse(MathPuzzle(7, 12, '×').check("85"))
        assertFalse(MathPuzzle(7, 12, '×').check("eighty"))
        val r = Random(7)
        repeat(200) { val p = MathPuzzle.random(r); assertTrue(p.prompt, p.answer >= 0) }
    }

    @Test fun `flip needs face up then a sustained face down`() {
        val d = MotionGestureDetector(flipHoldMs = 600)
        assertNull(d.onSample(0f, 0f, -9.8f, 0))      // already face down: ignored
        assertNull(d.onSample(0f, 0f, 9.8f, 100))     // face up
        assertNull(d.onSample(0f, 0f, -9.8f, 200))
        assertNull(d.onSample(0f, 0f, -9.8f, 700))
        assertEquals(MotionGesture.FLIP, d.onSample(0f, 0f, -9.8f, 800))
    }

    @Test fun `brief tilt is not a flip`() {
        val d = MotionGestureDetector(flipHoldMs = 600)
        d.onSample(0f, 0f, 9.8f, 0)
        assertNull(d.onSample(0f, 0f, -9.8f, 100))
        assertNull(d.onSample(0f, 0f, 2f, 300))       // came back up
        assertNull(d.onSample(0f, 0f, -9.8f, 400))
        assertNull(d.onSample(0f, 0f, -9.8f, 900))
    }

    @Test fun `three strong peaks in a second is a shake`() {
        val d = MotionGestureDetector()
        val hard = 30f
        assertNull(d.onSample(hard, 0f, 0f, 0))
        assertNull(d.onSample(hard, 0f, 0f, 50))      // same peak (too close)
        assertNull(d.onSample(hard, 0f, 0f, 300))
        assertEquals(MotionGesture.SHAKE, d.onSample(hard, 0f, 0f, 600))
    }

    @Test fun `slow peaks are not a shake`() {
        val d = MotionGestureDetector(shakeWindowMs = 1_200)
        d.onSample(30f, 0f, 0f, 0)
        d.onSample(30f, 0f, 0f, 1_000)
        assertNull(d.onSample(30f, 0f, 0f, 2_500))
    }
}

class TimerTest {
    private fun t(min: Int) = HabitTimer(1, "Nap", "😴", min * 60_000L)

    @Test fun `start pause resume reset`() {
        val idle = t(20)
        assertEquals(20 * 60_000L, idle.remaining(0))
        val running = idle.start(now = 1_000)
        assertEquals(TimerStatus.RUNNING, running.status)
        assertEquals(19 * 60_000L, running.remaining(61_000))
        val paused = running.pause(now = 61_000)
        assertEquals(TimerStatus.PAUSED, paused.status)
        assertEquals(19 * 60_000L, paused.remaining(10_000_000))           // frozen while paused
        val resumed = paused.start(now = 500_000)
        assertEquals(500_000 + 19 * 60_000L, resumed.endsAt)
        assertEquals(idle.durationMs, resumed.reset().remaining(0))
        assertEquals(TimerStatus.PAUSED, resumed.reset().status)
    }

    @Test fun `finishing and restarting`() {
        val running = t(2).start(0)
        assertFalse(running.isDue(119_999))
        assertTrue(running.isDue(120_000))
        val done = running.finish()
        assertEquals(0L, done.remaining(0))
        assertEquals(1f, done.progress(0), 0f)
        assertEquals(120_000L, done.start(1_000).remaining(1_000))       // restart from full
    }

    @Test fun `board finds the next due timer and completes only due ones`() {
        val a = HabitTimer(1, "Egg", "🥚", 360_000).start(0)
        val b = HabitTimer(2, "Teeth", "🪥", 120_000).start(0)
        val c = HabitTimer(3, "Study", "📚", 1_500_000)               // paused
        val board = listOf(a, b, c)
        assertTrue(TimerBoard.anyRunning(board))
        assertEquals(120_000L, TimerBoard.nextDueAt(board))
        val (updated, finished) = TimerBoard.completeDue(board, now = 130_000)
        assertEquals(listOf(2L), finished.map { it.id })
        assertEquals(TimerStatus.FINISHED, updated.first { it.id == 2L }.status)
        assertEquals(TimerStatus.RUNNING, updated.first { it.id == 1L }.status)
        assertEquals(360_000L, TimerBoard.nextDueAt(updated))
        assertNull(TimerBoard.nextDueAt(listOf(c)))
        assertFalse(TimerBoard.anyRunning(listOf(c)))
    }

    @Test fun `format rounds up and handles hours`() {
        assertEquals("2:00", TimerBoard.format(120_000))
        assertEquals("1:59", TimerBoard.format(119_000))
        assertEquals("0:01", TimerBoard.format(1))
        assertEquals("0:00", TimerBoard.format(0))
        assertEquals("1:05:09", TimerBoard.format((3600 + 5 * 60 + 9) * 1000L))
    }

    @Test fun `presets cover the requested habits`() {
        val minutes = TimerPresets.all.map { it.label to it.minutes }
        assertTrue(("Teeth Brush" to 2) in minutes)
        assertEquals(listOf(6, 8, 10), TimerPresets.all.filter { it.emoji == "🥚" }.map { it.minutes })
        // Study timers moved to Study Mode, where they lock the feeds.
        assertTrue(TimerPresets.all.none { it.label.contains("Study") })
        assertTrue(StudyPresets.all.any { it.minutes == 25 } && StudyPresets.all.any { it.minutes == 45 })
    }
}

class WorldClockTest {
    private val instant = Instant.parse("2026-11-27T20:00:00Z")

    @Test fun `offset labels`() {
        val utc = ZoneId.of("UTC")
        assertEquals("+5h 30m", WorldClock.offsetLabel(ZoneId.of("Asia/Kolkata"), utc, instant))
        assertEquals("-5h", WorldClock.offsetLabel(ZoneId.of("America/New_York"), utc, instant))
        assertEquals("+5h 45m", WorldClock.offsetLabel(ZoneId.of("Asia/Kathmandu"), utc, instant))
        assertEquals("Same time", WorldClock.offsetLabel(utc, utc, instant))
        assertEquals("-15m", WorldClock.offsetLabel(ZoneId.of("Asia/Kolkata"), ZoneId.of("Asia/Kathmandu"), instant))
    }

    @Test fun `day labels across midnight`() {
        val utc = ZoneId.of("UTC")
        assertEquals("Tomorrow", WorldClock.dayLabel(ZoneId.of("Asia/Tokyo"), utc, instant))      // 05:00 next day
        assertEquals("Today", WorldClock.dayLabel(ZoneId.of("Europe/Paris"), utc, instant))
        assertEquals("Yesterday", WorldClock.dayLabel(ZoneId.of("Pacific/Honolulu"), ZoneId.of("Asia/Tokyo"), instant))
    }

    @Test fun `curated cities are valid and searchable offline`() {
        WorldClock.CITIES.filter { it.zoneId != "Europe/Kyiv" }.forEach { assertTrue(it.zoneId, WorldClock.isValidZone(it.zoneId)) }
        assertEquals("Asia/Tokyo", WorldClock.search("tok").first().zoneId)
        // Curated cities come first (Mumbai, New Delhi, Kolkata), then tz zones such as Indian/Maldives.
        assertTrue(WorldClock.search("India").take(3).all { it.zoneId == "Asia/Kolkata" })
        assertTrue(WorldClock.search("Vienna").any { it.zoneId == "Europe/Vienna" }) // from the tz database
        assertEquals("Buenos Aires", WorldClock.cityForZone("America/Argentina/Buenos_Aires").name)
        assertEquals("Port Moresby", WorldClock.cityForZone("Pacific/Port_Moresby").name)
    }

    @Test fun `curated cities missing from the device tz database are not offered`() {
        val tiny = setOf("Asia/Tokyo", "Europe/Kiev")
        assertTrue(WorldClock.search("", tiny).all { it.zoneId == "Asia/Tokyo" })
    }
}

class TimerCodecTest {
    @org.junit.Test fun `timers round-trip through the saved form`() {
        val running = HabitTimer(3, "Study, then rest", "📚", 25 * 60_000L).start(1_000L)
        val paused = HabitTimer(7, "Tea 🍵", "🫖", 4 * 60_000L).start(0L).pause(60_000L)
        val back = TimerCodec.decode(TimerCodec.encode(listOf(running, paused)))
        org.junit.Assert.assertEquals(listOf(running, paused), back)
        org.junit.Assert.assertEquals(emptyList<HabitTimer>(), TimerCodec.decode("not,a,timer\n\n"))
    }
}

class StudyModeTest {
    private val now = 1_000_000L

    @org.junit.Test fun `a study session can't be paused or reset, only ended`() {
        val study = HabitTimer(1, "Study", "📚", 45 * 60_000L, kind = TimerKind.STUDY).start(now)
        org.junit.Assert.assertEquals(study, study.pause(now + 60_000))
        org.junit.Assert.assertEquals(TimerStatus.RUNNING, study.pause(now + 60_000).status)
        val habit = HabitTimer(2, "Tea", "🫖", 4 * 60_000L).start(now)
        org.junit.Assert.assertEquals(TimerStatus.PAUSED, habit.pause(now + 1_000).status)
    }

    @org.junit.Test fun `the lock follows the running study session only`() {
        val study = HabitTimer(1, "Study", "📚", 30 * 60_000L, kind = TimerKind.STUDY).start(now)
        val habit = HabitTimer(2, "Nap", "😴", 60 * 60_000L).start(now)
        org.junit.Assert.assertEquals(study.endsAt, TimerBoard.studyEndsAt(listOf(study, habit), now + 1))
        org.junit.Assert.assertNull(TimerBoard.studyEndsAt(listOf(habit), now))
        org.junit.Assert.assertNull(TimerBoard.studyEndsAt(listOf(study), study.endsAt)) // ended
    }

    @org.junit.Test fun `study sessions survive a restart and old saves still load`() {
        val study = HabitTimer(5, "Deep Study", "🧠", 60 * 60_000L, kind = TimerKind.STUDY).start(now)
        org.junit.Assert.assertEquals(listOf(study), TimerCodec.decode(TimerCodec.encode(listOf(study))))
        // A timer saved before Study Mode existed (7 fields) loads as an everyday timer.
        val old = TimerCodec.decode("3,VGVh,8J-rlg,240000,PAUSED,240000,0").single()
        org.junit.Assert.assertEquals(TimerKind.HABIT, old.kind)
    }

    @org.junit.Test fun `study stats add up minutes, sessions and the streak`() {
        val today = 20_000L
        val log = listOf(StudyEntry(today, 25), StudyEntry(today, 45), StudyEntry(today - 1, 30), StudyEntry(today - 3, 60))
        org.junit.Assert.assertEquals(70, StudyStats.minutesOn(log, today))
        org.junit.Assert.assertEquals(2, StudyStats.sessionsOn(log, today))
        org.junit.Assert.assertEquals(100, StudyStats.minutesInLast(log, today, 3))
        org.junit.Assert.assertEquals(2, StudyStats.streak(log, today))
        org.junit.Assert.assertEquals(log, StudyStats.decode(StudyStats.encode(log)))
    }
}
