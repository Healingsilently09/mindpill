package com.mindpill.app.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.mindpill.app.security.DeferredCipherFactory

@Database(
    entities = [ReelEventEntity::class, WatchSegmentEntity::class, ScheduleEntity::class, ChallengeRunEntity::class, AlarmEntity::class],
    version = 3,
    exportSchema = false,
)
abstract class MindPillDatabase : RoomDatabase() {
    abstract fun reelEventDao(): ReelEventDao
    abstract fun watchSegmentDao(): WatchSegmentDao
    abstract fun scheduleDao(): ScheduleDao
    abstract fun challengeDao(): ChallengeDao
    abstract fun alarmDao(): AlarmDao

    companion object {
        private const val NAME = "mindpill.db"

        @Volatile private var instance: MindPillDatabase? = null

        /** v2: watch segments record whether time was short-form (Reels/Shorts) or long-form video. */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `watch_segments` ADD COLUMN `kind` TEXT NOT NULL DEFAULT 'SHORT_FORM'")
            }
        }

        /** v3: Smart Alarms. Only adds a table; every existing table and row is kept as is. */
        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS `alarms` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `hour` INTEGER NOT NULL, `minute` INTEGER NOT NULL, `daysMask` INTEGER NOT NULL, `label` TEXT NOT NULL, `enabled` INTEGER NOT NULL, `ringtoneUri` TEXT, `vibrate` INTEGER NOT NULL, `snoozeMinutes` INTEGER NOT NULL, `maxSnoozes` INTEGER NOT NULL, `gradualVolume` INTEGER NOT NULL, `ringMinutes` INTEGER NOT NULL, `challenge` TEXT NOT NULL, `gesture` TEXT NOT NULL, `reminder` INTEGER NOT NULL, `snoozeCount` INTEGER NOT NULL, `snoozedUntil` INTEGER, `skipUntil` INTEGER)")
            }
        }

        fun get(context: Context): MindPillDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(context.applicationContext, MindPillDatabase::class.java, NAME)
                // SQLCipher: AES-256 on every page, key wrapped by Android Keystore (DatabaseKey),
                // opened on the first query (off the main thread), not while the app starts.
                .openHelperFactory(DeferredCipherFactory(context, NAME))
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3)
                .build()
                .also { instance = it }
        }
    }
}
