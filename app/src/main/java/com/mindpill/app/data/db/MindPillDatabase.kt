package com.mindpill.app.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [ReelEventEntity::class, WatchSegmentEntity::class, ScheduleEntity::class, ChallengeRunEntity::class],
    version = 2,
    exportSchema = false,
)
abstract class MindPillDatabase : RoomDatabase() {
    abstract fun reelEventDao(): ReelEventDao
    abstract fun watchSegmentDao(): WatchSegmentDao
    abstract fun scheduleDao(): ScheduleDao
    abstract fun challengeDao(): ChallengeDao

    companion object {
        @Volatile private var instance: MindPillDatabase? = null

        /** v2: watch segments record whether time was short-form (Reels/Shorts) or long-form video. */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `watch_segments` ADD COLUMN `kind` TEXT NOT NULL DEFAULT 'SHORT_FORM'")
            }
        }

        fun get(context: Context): MindPillDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(context.applicationContext, MindPillDatabase::class.java, "mindpill.db")
                .addMigrations(MIGRATION_1_2)
                .build()
                .also { instance = it }
        }
    }
}
