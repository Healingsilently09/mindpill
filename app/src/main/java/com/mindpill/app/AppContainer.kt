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
import kotlinx.coroutines.withContext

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

    /**
     * Optional account (Google sign-in) with end-to-end encrypted cloud backup. Without a Firebase project in
     * the build it reports NotConfigured and everything keeps working on the phone only.
     */
    val auth: com.mindpill.app.account.AuthManager by lazy {
        // The backup is end-to-end encrypted: Firestore only ever receives ciphertext.
        val backup = com.mindpill.app.account.EncryptedCloudStore(
            remote = com.mindpill.app.account.FirestoreBackupRemote(),
            keys = com.mindpill.app.security.KeystoreBackupKeys(context.applicationContext),
        )
        com.mindpill.app.account.AuthManager(
            backend = com.mindpill.app.account.FirebaseAuthBackend(context.applicationContext),
            profiles = com.mindpill.app.account.FirestoreUserRepository(),
            sync = com.mindpill.app.account.CloudSyncService(
                com.mindpill.app.account.RoomLocalStore(context.applicationContext, settings),
                backup,
            ),
            vault = backup,
        )
    }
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
    /** Today's counts as the pill shows them: instant on each reel, kept in step with the database. */
    val counts = com.mindpill.app.domain.LiveCounts()
}

class MindPillApp : Application() {
    lateinit var container: AppContainer
        private set

    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onCreate() {
        super.onCreate()
        // App Check and no Firestore disk cache, before any Firebase call.
        com.mindpill.app.account.installFirebaseHardening(this)
        container = AppContainer(this)
        appScope.launch { container.settings.ensureFirstUseDay() }
        // State that must outlive the process: running/paused timers (their end times keep
        // counting while the app is gone), the study log and the last Calm mix. Decrypting them
        // (and unwrapping the Keystore key on first use) happens off the main thread, so the first
        // frame never waits on crypto; anything that needs the data earlier loads it on demand.
        com.mindpill.app.audio.CalmAudio.attach(this)
        val app = this
        appScope.launch {
            val timers = com.mindpill.app.clock.TimerEngine.readSaved(app)
            val study = com.mindpill.app.clock.StudyLog.readSaved(app)
            val mix = com.mindpill.app.audio.CalmAudio.readSaved(app)
            withContext(Dispatchers.Main) {
                com.mindpill.app.clock.TimerEngine.applyRestored(app, timers)
                com.mindpill.app.clock.StudyLog.applyRestored(study)
                com.mindpill.app.audio.CalmAudio.applyRestored(mix)
            }
        }
        // Signed-in accounts merge this phone with their cloud backup once at start.
        appScope.launch { runCatching { container.auth.syncIfDue() } }
        // Top-centre live activity for timers and Calm audio; idle (no window) when nothing runs.
        com.mindpill.app.service.DynamicIsland.install(this)
    }
}

val Context.appContainer: AppContainer get() = (applicationContext as MindPillApp).container
