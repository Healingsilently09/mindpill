package com.mindpill.app.data

import com.mindpill.app.data.db.ChallengeDao
import com.mindpill.app.data.db.ChallengeRunEntity
import com.mindpill.app.data.db.ReelEventDao
import com.mindpill.app.data.db.ReelEventEntity
import com.mindpill.app.data.db.ScheduleDao
import com.mindpill.app.data.db.ScheduleEntity
import com.mindpill.app.data.db.WatchSegmentDao
import com.mindpill.app.data.db.WatchSegmentEntity
import com.mindpill.app.domain.ChallengeStatus
import com.mindpill.app.domain.Platform
import com.mindpill.app.domain.ReelEvent
import com.mindpill.app.domain.Schedule
import com.mindpill.app.domain.TimeWindow
import com.mindpill.app.domain.WatchKind
import com.mindpill.app.domain.WatchSegment
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

class UsageRepository(
    private val reels: ReelEventDao,
    private val watch: WatchSegmentDao,
    private val zone: () -> ZoneId = { ZoneId.systemDefault() },
) {
    suspend fun recordReel(platform: Platform, at: Long = System.currentTimeMillis()) {
        val zdt = Instant.ofEpochMilli(at).atZone(zone())
        reels.insert(ReelEventEntity(timestamp = at, epochDay = zdt.toLocalDate().toEpochDay(), hour = zdt.hour, platform = platform.name))
    }

    /** Several counted reels in one transaction (one encrypted write for a quick run of swipes). */
    suspend fun recordReels(events: List<Pair<Platform, Long>>) {
        if (events.isEmpty()) return
        val z = zone()
        reels.insertAll(
            events.map { (platform, at) ->
                val zdt = Instant.ofEpochMilli(at).atZone(z)
                ReelEventEntity(timestamp = at, epochDay = zdt.toLocalDate().toEpochDay(), hour = zdt.hour, platform = platform.name)
            },
        )
    }

    suspend fun recordWatch(segment: WatchSegment) {
        val day = Instant.ofEpochMilli(segment.start).atZone(zone()).toLocalDate().toEpochDay()
        watch.insert(
            WatchSegmentEntity(start = segment.start, epochDay = day, durationMs = segment.durationMs, platform = segment.platform.name, kind = segment.kind.name),
        )
    }

    fun observeCount(day: LocalDate): Flow<Int> = reels.observeCount(day.toEpochDay())

    suspend fun countOn(day: LocalDate): Int = reels.count(day.toEpochDay())

    /** One platform's count on [day]: Instagram Reels and YouTube Shorts are tracked apart. */
    fun observeCount(day: LocalDate, platform: Platform): Flow<Int> = reels.observeCountFor(day.toEpochDay(), platform.name)

    suspend fun countOn(day: LocalDate, platform: Platform): Int = reels.countFor(day.toEpochDay(), platform.name)

    /** Today's count per platform, live. */
    fun observeCounts(day: LocalDate): Flow<PlatformCounts> =
        kotlinx.coroutines.flow.combine(observeCount(day, Platform.INSTAGRAM), observeCount(day, Platform.YOUTUBE)) { ig, yt -> PlatformCounts(ig, yt) }

    fun observePlatformDayTotals(): Flow<Map<LocalDate, PlatformCounts>> =
        reels.observePlatformDayTotals().map(::toPlatformTotals)

    suspend fun platformDayTotals(): Map<LocalDate, PlatformCounts> = toPlatformTotals(reels.platformDayTotals())

    private fun toPlatformTotals(rows: List<com.mindpill.app.data.db.PlatformDayTotalRow>): Map<LocalDate, PlatformCounts> =
        rows.groupBy { it.day }.mapKeys { LocalDate.ofEpochDay(it.key) }.mapValues { (_, list) ->
            PlatformCounts(
                instagram = list.filter { it.platform == Platform.INSTAGRAM.name }.sumOf { it.total },
                youtube = list.filter { it.platform == Platform.YOUTUBE.name }.sumOf { it.total },
            )
        }

    fun observeDayTotals(): Flow<Map<LocalDate, Int>> =
        reels.observeDayTotals().map { rows -> rows.associate { LocalDate.ofEpochDay(it.day) to it.total } }

    suspend fun dayTotals(): Map<LocalDate, Int> = reels.dayTotals().associate { LocalDate.ofEpochDay(it.day) to it.total }

    fun observeReels(from: LocalDate, to: LocalDate): Flow<List<ReelEvent>> =
        reels.observeBetween(from.toEpochDay(), to.toEpochDay()).map { list -> list.mapNotNull { it.toDomain() } }

    fun observeWatch(from: LocalDate, to: LocalDate): Flow<List<WatchSegment>> =
        watch.observeBetween(from.toEpochDay(), to.toEpochDay()).map { list ->
            list.mapNotNull { e ->
                val kind = runCatching { WatchKind.valueOf(e.kind) }.getOrDefault(WatchKind.SHORT_FORM)
                Platform.fromKey(e.platform)?.let { WatchSegment(e.start, e.durationMs, it, kind) }
            }
        }

    /** Total watch time of one [kind] on [day], updating live as segments are saved. */
    fun observeWatchTotal(day: LocalDate, kind: WatchKind): Flow<Long> = watch.observeTotal(day.toEpochDay(), kind.name)

    suspend fun watchTotal(day: LocalDate, kind: WatchKind): Long = watch.total(day.toEpochDay(), kind.name)

    suspend fun reelTimesSince(since: Long): List<Long> = reels.timesSince(since)

    private fun ReelEventEntity.toDomain(): ReelEvent? = Platform.fromKey(platform)?.let { ReelEvent(timestamp, it) }
}

/** A day's short-video counts, kept separately per platform. */
data class PlatformCounts(val instagram: Int = 0, val youtube: Int = 0) {
    operator fun get(platform: Platform): Int = if (platform == Platform.INSTAGRAM) instagram else youtube
    val total: Int get() = instagram + youtube
}

class ScheduleRepository(private val dao: ScheduleDao) {
    val schedules: Flow<List<Schedule>> = dao.observeAll().map { list -> list.map { it.toDomain() } }

    suspend fun add(name: String, window: TimeWindow, days: Set<DayOfWeek>) {
        dao.insert(ScheduleEntity(name = name, startMinute = window.startMinute, endMinute = window.endMinute, daysMask = Schedule.daysToMask(days)))
    }

    suspend fun setEnabled(schedule: Schedule, enabled: Boolean) = dao.update(schedule.toEntity().copy(enabled = enabled))

    suspend fun delete(schedule: Schedule) = dao.delete(schedule.toEntity())

    private fun ScheduleEntity.toDomain() = Schedule(id, name, TimeWindow(startMinute, endMinute), Schedule.maskToDays(daysMask), enabled)

    private fun Schedule.toEntity() = ScheduleEntity(id, name, window.startMinute, window.endMinute, Schedule.daysToMask(days), enabled)
}

data class ChallengeRun(val id: Long, val challengeId: String, val startDay: LocalDate, val status: ChallengeStatus, val endedDay: LocalDate?)

class ChallengeRepository(private val dao: ChallengeDao) {
    val runs: Flow<List<ChallengeRun>> = dao.observeAll().map { list ->
        list.map {
            ChallengeRun(
                it.id, it.challengeId, LocalDate.ofEpochDay(it.startEpochDay),
                runCatching { ChallengeStatus.valueOf(it.status) }.getOrDefault(ChallengeStatus.ACTIVE),
                it.endedEpochDay?.let(LocalDate::ofEpochDay),
            )
        }
    }

    suspend fun start(challengeId: String, day: LocalDate) {
        dao.insert(ChallengeRunEntity(challengeId = challengeId, startEpochDay = day.toEpochDay(), status = ChallengeStatus.ACTIVE.name))
    }

    suspend fun finish(run: ChallengeRun, status: ChallengeStatus, day: LocalDate) {
        dao.update(ChallengeRunEntity(run.id, run.challengeId, run.startDay.toEpochDay(), status.name, day.toEpochDay()))
    }

    suspend fun remove(run: ChallengeRun) {
        dao.delete(ChallengeRunEntity(run.id, run.challengeId, run.startDay.toEpochDay(), run.status.name, run.endedDay?.toEpochDay()))
    }
}
