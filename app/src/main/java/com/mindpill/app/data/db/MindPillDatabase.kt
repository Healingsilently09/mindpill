package com.mindpill.app.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [ReelEventEntity::class, WatchSegmentEntity::class, ScheduleEntity::class, ChallengeRunEntity::class],
    version = 1,
    exportSchema = false,
)
abstract class MindPillDatabase : RoomDatabase() {
    abstract fun reelEventDao(): ReelEventDao
    abstract fun watchSegmentDao(): WatchSegmentDao
    abstract fun scheduleDao(): ScheduleDao
    abstract fun challengeDao(): ChallengeDao

    companion object {
        @Volatile private var instance: MindPillDatabase? = null

        fun get(context: Context): MindPillDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(context.applicationContext, MindPillDatabase::class.java, "mindpill.db")
                .build()
                .also { instance = it }
        }
    }
}
