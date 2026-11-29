package com.mindpill.app

import android.app.Application
import android.content.Context
import com.mindpill.app.data.AlarmRepository
import com.mindpill.app.data.ChallengeRepository
import com.mindpill.app.data.ClockSettingsRepository
import com.mindpill.app.clock.AlarmScheduler
import com.mindpill.app.data.ScheduleRepository
import com.mindpill.app.data.UsageRepository
import com.mindpill.app.data.db.MindPillDatabase
import com.mindpill.app.data.settings.SettingsRepository
import com.mindpill.app.domain.Platform
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/** Manual dependency container: everything stays on-device. */
class AppContainer(context: Context) {
    private val db = MindPillDatabase.get(context)
    val settings = SettingsRepository(context)
    val usage = UsageRepository(db.reelEventDao(), db.watchSegmentDao())
    val schedules = ScheduleRepository(db.scheduleDao())
    val challenges = ChallengeRepository(db.challengeDao())
    val alarms = AlarmRepository(db.alarmDao())
    val clockSettings = ClockSettingsRepository(context)
    val alarmScheduler = AlarmScheduler(context.applicationContext)
}

/** In-process live state shared between the accessibility service, the overlay service and the UI. */
object LiveState {
    /** The Reels/Shorts surface currently on screen, or null. */
    val activeSurface = MutableStateFlow<Platform?>(null)
    val accessibilityConnected = MutableStateFlow(false)
    /** True while MindPill's own screen is visible (the Dynamic Island steps aside then). */
    val appInForeground = MutableStateFlow(false)
    /** Screen bounds of the Reels/Shorts Brain Pill while it shows (the island avoids it). */
    val pillBounds = MutableStateFlow<android.graphics.Rect?>(null)
}

class MindPillApp : Application() {
    lateinit var container: AppContainer
        private set

    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        appScope.launch { container.settings.ensureFirstUseDay() }
        // State that must outlive the process: running/paused timers (their end times keep
        // counting while the app is gone) and the last Calm mix. Tiny files, read once here.
        com.mindpill.app.clock.TimerEngine.restore(this)
        com.mindpill.app.clock.StudyLog.restore(this)
        com.mindpill.app.audio.CalmAudio.restore(this)
        // Top-centre live activity for timers and Calm audio; idle (no window) when nothing runs.
        com.mindpill.app.service.DynamicIsland.install(this)
    }
}

val Context.appContainer: AppContainer get() = (applicationContext as MindPillApp).container
