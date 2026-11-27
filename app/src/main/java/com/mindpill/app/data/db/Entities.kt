package com.mindpill.app.data.db

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/** One counted Reel/Short swipe. [epochDay] and [hour] are in the device's local time zone. */
@Entity(tableName = "reel_events", indices = [Index("epochDay"), Index("timestamp")])
data class ReelEventEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val timestamp: Long,
    val epochDay: Long,
    val hour: Int,
    val platform: String,
)

/** Time spent on a Reels/Shorts surface. */
@Entity(tableName = "watch_segments", indices = [Index("epochDay")])
data class WatchSegmentEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val start: Long,
    val epochDay: Long,
    val durationMs: Long,
    val platform: String,
)

@Entity(tableName = "schedules")
data class ScheduleEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val startMinute: Int,
    val endMinute: Int,
    val daysMask: Int,
    val enabled: Boolean = true,
)

@Entity(tableName = "challenge_runs")
data class ChallengeRunEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val challengeId: String,
    val startEpochDay: Long,
    val status: String,
    val endedEpochDay: Long? = null,
)

data class DayTotalRow(val day: Long, val total: Int)
