package com.mindpill.app.account

import android.content.Context
import com.mindpill.app.clock.StudyLog
import com.mindpill.app.data.db.ChallengeRunEntity
import com.mindpill.app.data.db.MindPillDatabase
import com.mindpill.app.data.db.ReelEventEntity
import com.mindpill.app.data.db.ScheduleEntity
import com.mindpill.app.data.db.WatchSegmentEntity
import com.mindpill.app.data.settings.SettingsRepository
import com.mindpill.app.domain.sync.ChallengeRecord
import com.mindpill.app.domain.sync.ReelRecord
import com.mindpill.app.domain.sync.ScheduleRecord
import com.mindpill.app.domain.sync.SyncDelta
import com.mindpill.app.domain.sync.SyncSnapshot
import com.mindpill.app.domain.sync.WatchRecord
import com.mindpill.app.widget.MindPillWidgetProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId

/** This phone's data for cloud sync: Room (reels, watch time, schedules, challenges), settings, study log. */
class RoomLocalStore(private val context: Context, private val settings: SettingsRepository) : LocalStore {
    private val db = MindPillDatabase.get(context)

    override suspend fun snapshot(): SyncSnapshot = withContext(Dispatchers.IO) {
        val (values, updatedAt) = settings.exportForSync()
        SyncSnapshot(
            reels = db.reelEventDao().keys().map { ReelRecord(it.timestamp, it.platform) }.toSet(),
            watch = db.watchSegmentDao().keys().map { WatchRecord(it.start, it.durationMs, it.platform, it.kind) }.toSet(),
            schedules = db.scheduleDao().all().map { ScheduleRecord(it.name, it.startMinute, it.endMinute, it.daysMask, it.enabled) }.toSet(),
            challenges = db.challengeDao().all().map { ChallengeRecord(it.challengeId, it.startEpochDay, it.status, it.endedEpochDay) }.toSet(),
            study = withContext(Dispatchers.Main) { StudyLog.ensureRestored(context); StudyLog.entries.value }.groupBy({ it.epochDay }, { it.minutes }),
            settings = values,
            settingsUpdatedAt = updatedAt,
        )
    }

    override suspend fun apply(delta: SyncDelta) {
        withContext(Dispatchers.IO) {
            val zone = ZoneId.systemDefault()
            if (delta.reels.isNotEmpty()) {
                db.reelEventDao().insertAll(
                    delta.reels.map { r ->
                        val t = Instant.ofEpochMilli(r.timestamp).atZone(zone)
                        ReelEventEntity(timestamp = r.timestamp, epochDay = t.toLocalDate().toEpochDay(), hour = t.hour, platform = r.platform)
                    },
                )
            }
            if (delta.watch.isNotEmpty()) {
                db.watchSegmentDao().insertAll(
                    delta.watch.map { w ->
                        val day = Instant.ofEpochMilli(w.start).atZone(zone).toLocalDate().toEpochDay()
                        WatchSegmentEntity(start = w.start, epochDay = day, durationMs = w.durationMs, platform = w.platform, kind = w.kind)
                    },
                )
            }
            delta.schedules.forEach { s ->
                db.scheduleDao().insert(ScheduleEntity(name = s.name, startMinute = s.startMinute, endMinute = s.endMinute, daysMask = s.daysMask, enabled = s.enabled))
            }
            if (delta.challenges.isNotEmpty()) {
                val existing = db.challengeDao().all().associateBy { "${it.challengeId}|${it.startEpochDay}" }
                delta.challenges.forEach { c ->
                    val row = existing[c.identity]
                    if (row == null) {
                        db.challengeDao().insert(ChallengeRunEntity(challengeId = c.challengeId, startEpochDay = c.startEpochDay, status = c.status, endedEpochDay = c.endedEpochDay))
                    } else {
                        db.challengeDao().update(row.copy(status = c.status, endedEpochDay = c.endedEpochDay))
                    }
                }
            }
            delta.settings?.let { settings.importFromSync(it, delta.settingsUpdatedAt) }
        }
        withContext(Dispatchers.Main) { StudyLog.replaceDays(context, delta.study) }
        MindPillWidgetProvider.requestUpdate(context)
    }
}
