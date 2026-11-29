package com.mindpill.app.data.db

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface ReelEventDao {
    @Insert
    suspend fun insert(event: ReelEventEntity): Long

    @Query("SELECT COUNT(*) FROM reel_events WHERE epochDay = :day")
    fun observeCount(day: Long): Flow<Int>

    @Query("SELECT COUNT(*) FROM reel_events WHERE epochDay = :day")
    suspend fun count(day: Long): Int

    @Query("SELECT COUNT(*) FROM reel_events WHERE epochDay = :day AND platform = :platform")
    fun observeCountFor(day: Long, platform: String): Flow<Int>

    @Query("SELECT COUNT(*) FROM reel_events WHERE epochDay = :day AND platform = :platform")
    suspend fun countFor(day: Long, platform: String): Int

    @Query("SELECT epochDay AS day, platform AS platform, COUNT(*) AS total FROM reel_events GROUP BY epochDay, platform")
    fun observePlatformDayTotals(): Flow<List<PlatformDayTotalRow>>

    @Query("SELECT epochDay AS day, platform AS platform, COUNT(*) AS total FROM reel_events GROUP BY epochDay, platform")
    suspend fun platformDayTotals(): List<PlatformDayTotalRow>

    @Query("SELECT * FROM reel_events WHERE epochDay BETWEEN :from AND :to ORDER BY timestamp")
    fun observeBetween(from: Long, to: Long): Flow<List<ReelEventEntity>>

    @Query("SELECT * FROM reel_events WHERE epochDay BETWEEN :from AND :to ORDER BY timestamp")
    suspend fun between(from: Long, to: Long): List<ReelEventEntity>

    @Query("SELECT epochDay AS day, COUNT(*) AS total FROM reel_events GROUP BY epochDay")
    fun observeDayTotals(): Flow<List<DayTotalRow>>

    @Query("SELECT epochDay AS day, COUNT(*) AS total FROM reel_events GROUP BY epochDay")
    suspend fun dayTotals(): List<DayTotalRow>

    @Query("SELECT timestamp FROM reel_events WHERE timestamp >= :since ORDER BY timestamp")
    suspend fun timesSince(since: Long): List<Long>

    /** Every counted reel's identity, for cloud sync. */
    @Query("SELECT timestamp, platform FROM reel_events")
    suspend fun keys(): List<ReelKeyRow>

    @Insert
    suspend fun insertAll(events: List<ReelEventEntity>)
}

@Dao
interface WatchSegmentDao {
    @Insert
    suspend fun insert(segment: WatchSegmentEntity): Long

    @Query("SELECT * FROM watch_segments WHERE epochDay BETWEEN :from AND :to")
    fun observeBetween(from: Long, to: Long): Flow<List<WatchSegmentEntity>>

    @Query("SELECT COALESCE(SUM(durationMs), 0) FROM watch_segments WHERE epochDay = :day AND kind = :kind")
    fun observeTotal(day: Long, kind: String): Flow<Long>

    @Query("SELECT COALESCE(SUM(durationMs), 0) FROM watch_segments WHERE epochDay = :day AND kind = :kind")
    suspend fun total(day: Long, kind: String): Long

    @Query("SELECT start, durationMs, platform, kind FROM watch_segments")
    suspend fun keys(): List<WatchKeyRow>

    @Insert
    suspend fun insertAll(segments: List<WatchSegmentEntity>)
}

@Dao
interface ScheduleDao {
    @Query("SELECT * FROM schedules ORDER BY startMinute")
    fun observeAll(): Flow<List<ScheduleEntity>>

    @Query("SELECT * FROM schedules")
    suspend fun all(): List<ScheduleEntity>

    @Insert
    suspend fun insert(schedule: ScheduleEntity): Long

    @Update
    suspend fun update(schedule: ScheduleEntity)

    @Delete
    suspend fun delete(schedule: ScheduleEntity)
}

@Dao
interface ChallengeDao {
    @Query("SELECT * FROM challenge_runs ORDER BY startEpochDay DESC, id DESC")
    fun observeAll(): Flow<List<ChallengeRunEntity>>

    @Query("SELECT * FROM challenge_runs")
    suspend fun all(): List<ChallengeRunEntity>

    @Insert
    suspend fun insert(run: ChallengeRunEntity): Long

    @Update
    suspend fun update(run: ChallengeRunEntity)

    @Delete
    suspend fun delete(run: ChallengeRunEntity)
}
