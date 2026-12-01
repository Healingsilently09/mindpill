package com.mindpill.app.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.mindpill.app.AppContainer
import com.mindpill.app.appContainer
import com.mindpill.app.data.ChallengeRun
import com.mindpill.app.data.PlatformCounts
import com.mindpill.app.domain.MoodCalculator
import com.mindpill.app.data.settings.AppSettings
import com.mindpill.app.data.settings.IslandMode
import com.mindpill.app.data.settings.PillSize
import com.mindpill.app.data.settings.ThemeMode
import com.mindpill.app.domain.Badge
import com.mindpill.app.domain.BadgeCalculator
import com.mindpill.app.domain.BlockDecision
import com.mindpill.app.domain.BlockEngine
import com.mindpill.app.domain.Challenge
import com.mindpill.app.domain.ChallengeCatalog
import com.mindpill.app.domain.ChallengeEvaluator
import com.mindpill.app.domain.ChallengeProgress
import com.mindpill.app.domain.ChallengeStatus
import com.mindpill.app.domain.DayResult
import com.mindpill.app.domain.DaySummary
import com.mindpill.app.domain.DayTimeline
import com.mindpill.app.domain.Platform
import com.mindpill.app.domain.Schedule
import com.mindpill.app.domain.ShieldMatcher
import com.mindpill.app.domain.StatsAggregator
import com.mindpill.app.domain.StreakCalculator
import com.mindpill.app.domain.TimeWindow
import com.mindpill.app.domain.TimelineSegment
import com.mindpill.app.domain.WatchKind
import com.mindpill.app.clock.TimerEngine
import com.mindpill.app.clock.StudyLog
import com.mindpill.app.domain.clock.TimerBoard
import com.mindpill.app.domain.clock.StudyEntry
import com.mindpill.app.domain.clock.HabitTimer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime

@Composable
inline fun <reified VM : ViewModel> containerViewModel(crossinline create: (AppContainer) -> VM): VM {
    val context = LocalContext.current
    return viewModel(factory = viewModelFactory { initializer { create(context.appContainer) } })
}

/** Emits the current local time every [periodMs], so "today" rolls over at midnight. */
fun clockFlow(periodMs: Long = 30_000): Flow<LocalDateTime> = flow {
    while (true) {
        emit(LocalDateTime.now())
        delay(periodMs)
    }
}

fun dateFlow(): Flow<LocalDate> = clockFlow().map { it.toLocalDate() }.distinctUntilChanged()

/**
 * Every screen's state is computed off the main thread: the combines (counts, streaks, weekly
 * charts, block decisions) run on [Dispatchers.Default], and only the finished, de-duplicated
 * state reaches the UI. Database emissions after each counted reel no longer cost frames.
 */
private fun <T> Flow<T>.stateIn(vm: ViewModel, initial: T): StateFlow<T> =
    flowOn(Dispatchers.Default).stateIn(vm.viewModelScope, SharingStarted.WhileSubscribed(5_000), initial)

fun AppSettings.firstDay(today: LocalDate): LocalDate =
    if (firstUseEpochDay >= 0) LocalDate.ofEpochDay(firstUseEpochDay).coerceAtMost(today) else today

private fun LocalDate.coerceAtMost(other: LocalDate) = if (isAfter(other)) other else this

// ---- Today --------------------------------------------------------------------------------

/** One short-video feed today: its own count, its own limit and its own lock decision. */
@Immutable
data class FeedToday(
    val platform: Platform,
    val count: Int = 0,
    val limit: Int = 50,
    val decision: BlockDecision = BlockDecision.Open,
) {
    val fraction: Float get() = MoodCalculator.fraction(count, limit)
    val left: Int get() = MoodCalculator.remaining(count, limit)
}

@Immutable
data class TodayState(
    val loaded: Boolean = false,
    val today: LocalDate = LocalDate.now(),
    val instagram: FeedToday = FeedToday(Platform.INSTAGRAM),
    val youtube: FeedToday = FeedToday(Platform.YOUTUBE),
    val streak: Int = 0,
    val manualLock: Boolean = false,
    val strictLock: Boolean = false,
    val atLimitEnabled: Boolean = true,
) {
    val feeds: List<FeedToday> get() = listOf(instagram, youtube)
    fun feed(platform: Platform): FeedToday = if (platform == Platform.INSTAGRAM) instagram else youtube

    /** The mascot follows whichever feed is closest to its own limit. */
    val worstFraction: Float get() = maxOf(instagram.fraction, youtube.fraction)
}

/** Today's deep-dive (long-form video) time against its separate limit. */
@Immutable
data class LongVideoToday(val watchedMs: Long = 0, val limitEnabled: Boolean = false, val limitMinutes: Int = 60)

@OptIn(ExperimentalCoroutinesApi::class)
class TodayViewModel(private val c: AppContainer) : ViewModel() {
    private val clock = clockFlow()
    private val counts = clock.map { it.toLocalDate() }.distinctUntilChanged().flatMapLatest { c.usage.observeCounts(it) }

    private val studyUntil = TimerEngine.timers.map { TimerBoard.studyEndsAt(it, System.currentTimeMillis()) }.distinctUntilChanged()
    private val schedulesAndStudy = combine(c.schedules.schedules, studyUntil) { a, b -> a to b }

    val state: StateFlow<TodayState> = combine(clock, counts, c.usage.observeDayTotals(), c.settings.settings, schedulesAndStudy) { now, counts, totals, s, (schedules, study) ->
        val today = now.toLocalDate()
        val merged = totals + (today to counts.total)
        val config = s.blockConfig(schedules).copy(cooldownEnabled = false, studyUntil = study)
        val zoned = now.atZone(ZoneId.systemDefault())
        fun feed(p: Platform) = FeedToday(p, counts[p], s.limitFor(p), BlockEngine.evaluate(config, zoned, p, counts[p]))
        TodayState(
            loaded = true,
            today = today,
            instagram = feed(Platform.INSTAGRAM),
            youtube = feed(Platform.YOUTUBE),
            streak = StreakCalculator.current(merged, s.combinedLimit, today, s.firstDay(today)),
            manualLock = s.manualLock,
            strictLock = s.strictLock,
            atLimitEnabled = s.atLimitEnabled,
        )
    }.stateIn(this, TodayState())

    val longVideo: StateFlow<LongVideoToday> = combine(
        dateFlow().flatMapLatest { c.usage.observeWatchTotal(it, WatchKind.LONG_FORM) },
        c.settings.settings,
    ) { ms, s -> LongVideoToday(ms, s.longVideoLimitEnabled, s.longVideoLimitMinutes) }
        .stateIn(this, LongVideoToday())

    fun setManualLock(on: Boolean) = viewModelScope.launch { c.settings.setManualLock(on) }

    fun setLimit(platform: Platform, v: Int, onSaved: () -> Unit = {}) = viewModelScope.launch {
        c.settings.setLimit(platform, v)
        onSaved()
    }

    fun setAtLimit(on: Boolean) = viewModelScope.launch { c.settings.setAtLimit(on) }
}

// ---- Blocks -------------------------------------------------------------------------------

@Immutable
data class BlocksState(
    val settings: AppSettings = AppSettings(),
    val schedules: List<Schedule> = emptyList(),
    val segments: List<TimelineSegment> = emptyList(),
    val nowMinute: Int = 0,
    val decisions: Map<Platform, BlockDecision> = Platform.entries.associateWith { BlockDecision.Open },
    val counts: PlatformCounts = PlatformCounts(),
)

@OptIn(ExperimentalCoroutinesApi::class)
class BlocksViewModel(private val c: AppContainer) : ViewModel() {
    private val clock = clockFlow()
    private val counts = clock.map { it.toLocalDate() }.distinctUntilChanged().flatMapLatest { c.usage.observeCounts(it) }

    private val studyUntil = TimerEngine.timers.map { TimerBoard.studyEndsAt(it, System.currentTimeMillis()) }.distinctUntilChanged()

    val state: StateFlow<BlocksState> = combine(clock, c.settings.settings, c.schedules.schedules, counts, studyUntil) { now, s, schedules, counts, study ->
        val config = s.blockConfig(schedules).copy(studyUntil = study)
        val zoned = now.atZone(ZoneId.systemDefault())
        BlocksState(
            settings = s,
            schedules = schedules,
            segments = DayTimeline.segments(config, now.dayOfWeek),
            nowMinute = TimeWindow.minuteOf(now),
            decisions = Platform.entries.associateWith { p -> BlockEngine.evaluate(config.copy(cooldownEnabled = false), zoned, p, counts[p]) },
            counts = counts,
        )
    }.stateIn(this, BlocksState())

    fun setLimit(platform: Platform, v: Int) = viewModelScope.launch { c.settings.setLimit(platform, v) }

    fun setNightLock(on: Boolean) = viewModelScope.launch { c.settings.setNightLock(on) }
    fun setNightWindow(start: Int, end: Int) = viewModelScope.launch { c.settings.setNightWindow(start, end) }
    fun setAtLimit(on: Boolean) = viewModelScope.launch { c.settings.setAtLimit(on) }
    fun setCooldown(on: Boolean) = viewModelScope.launch { c.settings.setCooldown(on) }
    fun setCooldownRule(reels: Int, hours: Int) = viewModelScope.launch { c.settings.setCooldownRule(reels, hours) }
    fun setStrictLock(on: Boolean) = viewModelScope.launch { c.settings.setStrictLock(on) }
}

// ---- Study Mode ---------------------------------------------------------------------------

@Immutable
data class StudyState(
    val session: HabitTimer? = null,
    val log: List<StudyEntry> = emptyList(),
    val schedules: List<Schedule> = emptyList(),
    val strictLock: Boolean = false,
    val today: LocalDate = LocalDate.now(),
)

/** Everything focus-related in one place: sessions, their log, and the recurring focus schedules. */
class StudyViewModel(private val c: AppContainer) : ViewModel() {
    val state: StateFlow<StudyState> = combine(TimerEngine.timers, StudyLog.entries, c.schedules.schedules, c.settings.settings, dateFlow()) { timers, log, schedules, s, today ->
        StudyState(
            session = timers.firstOrNull { it.isStudy && it.status == com.mindpill.app.domain.clock.TimerStatus.RUNNING },
            log = log,
            schedules = schedules,
            strictLock = s.strictLock,
            today = today,
        )
    }.stateIn(this, StudyState())

    fun addSchedule(name: String, window: TimeWindow, days: Set<DayOfWeek>) = viewModelScope.launch { c.schedules.add(name, window, days) }
    fun setScheduleEnabled(s: Schedule, on: Boolean) = viewModelScope.launch { c.schedules.setEnabled(s, on) }
    fun deleteSchedule(s: Schedule) = viewModelScope.launch { c.schedules.delete(s) }
}

// ---- Battle -------------------------------------------------------------------------------

@Immutable
data class ActiveChallenge(val run: ChallengeRun, val challenge: Challenge, val progress: ChallengeProgress)

@Immutable
data class BattleState(
    val streak: Int = 0,
    val bestStreak: Int = 0,
    val goalDays: Int = 0,
    val lastDays: List<Pair<LocalDate, DayResult>> = emptyList(),
    val active: List<ActiveChallenge> = emptyList(),
    val finished: List<ActiveChallenge> = emptyList(),
    val available: List<Challenge> = ChallengeCatalog.all,
    val badges: List<Badge> = emptyList(),
)

@OptIn(ExperimentalCoroutinesApi::class)
class BattleViewModel(private val c: AppContainer) : ViewModel() {
    private val date = dateFlow()

    private val summaries: Flow<Map<LocalDate, DaySummary>> = combine(c.challenges.runs, date) { runs, today ->
        val from = runs.filter { it.status == ChallengeStatus.ACTIVE }.minOfOrNull { it.startDay } ?: today
        from to today
    }.distinctUntilChanged().flatMapLatest { (from, today) ->
        c.usage.observeReels(from, today).map { StatsAggregator.summaries(it, ZoneId.systemDefault()) }
    }

    val state: StateFlow<BattleState> = combine(date, c.settings.settings, c.usage.observeDayTotals(), c.challenges.runs, summaries) { today, s, totals, runs, sums ->
        val first = s.firstDay(today)
        val limit = s.combinedLimit
        val evaluated = runs.mapNotNull { run ->
            val ch = ChallengeCatalog.byId(run.challengeId) ?: return@mapNotNull null
            val progress = if (run.status == ChallengeStatus.ACTIVE) {
                ChallengeEvaluator.evaluate(ch, run.startDay, today, limit) { sums[it] ?: DaySummary.Empty }
            } else {
                ChallengeProgress(run.status, if (run.status == ChallengeStatus.COMPLETED) ch.days else 0, ch.days, false)
            }
            ActiveChallenge(run, ch, progress)
        }
        evaluated.filter { it.run.status == ChallengeStatus.ACTIVE && it.progress.status != ChallengeStatus.ACTIVE }
            .forEach { persistOutcome(it, today) }

        val active = evaluated.filter { it.run.status == ChallengeStatus.ACTIVE && it.progress.status == ChallengeStatus.ACTIVE }
        val activeIds = active.map { it.challenge.id }.toSet()
        val completed = runs.count { it.status == ChallengeStatus.COMPLETED }
        val best = StreakCalculator.best(totals, limit, today, first)
        val goalDays = StreakCalculator.successDays(totals, limit, today, first)
        BattleState(
            streak = StreakCalculator.current(totals, limit, today, first),
            bestStreak = best,
            goalDays = goalDays,
            lastDays = (13 downTo 0).map { today.minusDays(it.toLong()) }.map { it to StreakCalculator.resultFor(it, totals, limit, today, first) },
            active = active,
            finished = evaluated.filter { it.run.status != ChallengeStatus.ACTIVE }.take(6),
            available = ChallengeCatalog.all.filter { it.id !in activeIds },
            badges = BadgeCalculator.compute(best, goalDays, completed),
        )
    }.stateIn(this, BattleState())

    private val persisting = mutableSetOf<Long>()

    private fun persistOutcome(a: ActiveChallenge, today: LocalDate) {
        if (!persisting.add(a.run.id)) return
        viewModelScope.launch { c.challenges.finish(a.run, a.progress.status, today) }
    }

    fun start(challenge: Challenge) = viewModelScope.launch { c.challenges.start(challenge.id, LocalDate.now()) }
    fun giveUp(a: ActiveChallenge) = viewModelScope.launch { c.challenges.finish(a.run, ChallengeStatus.FAILED, LocalDate.now()) }
    fun dismiss(a: ActiveChallenge) = viewModelScope.launch { c.challenges.remove(a.run) }
}

// ---- Progress -----------------------------------------------------------------------------

enum class ProgressMode { DAILY, WEEKLY }

@Immutable
data class ProgressState(
    val mode: ProgressMode = ProgressMode.DAILY,
    val anchor: LocalDate = LocalDate.now(),
    val today: LocalDate = LocalDate.now(),
    val bars: List<Int> = List(24) { 0 },
    val highlight: Int = -1,
    val totalReels: Int = 0,
    val watchMs: Long = 0,
    val longWatchMs: Long = 0,
    val byPlatform: Map<Platform, Int> = emptyMap(),
    val watchByPlatform: Map<Platform, Long> = emptyMap(),
    val week: List<Pair<LocalDate, DayResult>> = emptyList(),
    val instagramLimit: Int = 50,
    val youtubeLimit: Int = 50,
) {
    fun count(p: Platform): Int = byPlatform[p] ?: 0
    fun limit(p: Platform): Int = if (p == Platform.INSTAGRAM) instagramLimit else youtubeLimit

    val canGoForward: Boolean
        get() = when (mode) {
            ProgressMode.DAILY -> anchor.isBefore(today)
            ProgressMode.WEEKLY -> StreakCalculator.weekOf(anchor).last().isBefore(today)
        }
}

@OptIn(ExperimentalCoroutinesApi::class)
class ProgressViewModel(private val c: AppContainer) : ViewModel() {
    private val mode = MutableStateFlow(ProgressMode.DAILY)
    private val anchor = MutableStateFlow(LocalDate.now())

    private val range = combine(mode, anchor) { m, a ->
        when (m) {
            ProgressMode.DAILY -> Triple(m, a, a)
            ProgressMode.WEEKLY -> StreakCalculator.weekOf(a).let { Triple(m, it.first(), it.last()) }
        }
    }

    private val data = range.flatMapLatest { (m, from, to) ->
        combine(c.usage.observeReels(from, to), c.usage.observeWatch(from, to)) { reels, watch -> Triple(Triple(m, from, to), reels, watch) }
    }

    val state: StateFlow<ProgressState> = combine(data, anchor, dateFlow(), c.settings.settings, c.usage.observeDayTotals()) { (r, reels, watch), a, today, s, totals ->
        val (m, from, to) = r
        val zone = ZoneId.systemDefault()
        val bars = when (m) {
            ProgressMode.DAILY -> StatsAggregator.hourly(reels, zone).toList()
            ProgressMode.WEEKLY -> StatsAggregator.dailyTotals(reels, from, to, zone)
        }
        val highlight = when {
            m == ProgressMode.DAILY && a == today -> ZonedDateTime.now(zone).hour
            m == ProgressMode.WEEKLY && !today.isBefore(from) && !today.isAfter(to) -> today.dayOfWeek.value - 1
            else -> -1
        }
        ProgressState(
            mode = m,
            anchor = a,
            today = today,
            bars = bars,
            highlight = highlight,
            totalReels = reels.size,
            watchMs = watch.filter { it.kind == WatchKind.SHORT_FORM }.sumOf { it.durationMs },
            longWatchMs = watch.filter { it.kind == WatchKind.LONG_FORM }.sumOf { it.durationMs },
            byPlatform = StatsAggregator.byPlatform(reels),
            watchByPlatform = StatsAggregator.watchByPlatform(watch.filter { it.kind == WatchKind.SHORT_FORM }),
            week = StreakCalculator.weekOf(a).let { days ->
                val results = StreakCalculator.weekResults(a, totals, s.combinedLimit, today, s.firstDay(today))
                days.zip(results)
            },
            instagramLimit = s.instagramLimit,
            youtubeLimit = s.youtubeLimit,
        )
    }.stateIn(this, ProgressState())

    fun setMode(m: ProgressMode) {
        mode.value = m
    }

    fun shift(forward: Boolean) {
        val step = if (mode.value == ProgressMode.DAILY) 1L else 7L
        val next = if (forward) anchor.value.plusDays(step) else anchor.value.minusDays(step)
        anchor.value = if (next.isAfter(LocalDate.now())) LocalDate.now() else next
    }
}

// ---- Settings -----------------------------------------------------------------------------

class SettingsViewModel(private val c: AppContainer) : ViewModel() {
    val settings: StateFlow<AppSettings?> = c.settings.settings.stateIn(this, null)

    /** Saves one platform's daily limit, then calls [onSaved] (e.g. to refresh the widget). */
    fun setLimit(platform: Platform, v: Int, onSaved: () -> Unit = {}) = viewModelScope.launch {
        c.settings.setLimit(platform, v)
        onSaved()
    }

    fun setGlassTranslucency(v: Float) = viewModelScope.launch { c.settings.setGlassTranslucency(v) }
    fun setIslandMode(v: IslandMode) = viewModelScope.launch { c.settings.setIslandMode(v) }

    fun parseDailyLimit(raw: String): Int? = AppSettings.parseDailyLimit(raw)
    fun setPillEnabled(v: Boolean) = viewModelScope.launch { c.settings.setPillEnabled(v) }
    fun setPillSize(v: PillSize) = viewModelScope.launch { c.settings.setPillSize(v) }
    fun setShield(v: Boolean) = viewModelScope.launch { c.settings.setShield(v) }
    fun setShieldStrict(v: Boolean) = viewModelScope.launch { c.settings.setShieldStrict(v) }
    fun setOnboardingDone(v: Boolean) = viewModelScope.launch { c.settings.setOnboardingDone(v) }
    fun setThemeMode(v: ThemeMode) = viewModelScope.launch { c.settings.setThemeMode(v) }
    fun setLongVideoLimit(on: Boolean) = viewModelScope.launch { c.settings.setLongVideoLimit(on) }
    fun setLockPinHash(hash: String?) = viewModelScope.launch { c.settings.setLockPinHash(hash) }
    fun setLongVideoMinutes(v: Int) = viewModelScope.launch { c.settings.setLongVideoMinutes(v) }

    /** Returns false when the keyword is empty after normalisation. */
    fun addKeyword(raw: String): Boolean {
        val k = ShieldMatcher.normalizeKeyword(raw)
        if (k.isEmpty()) return false
        val current = settings.value?.shieldKeywords.orEmpty()
        viewModelScope.launch { c.settings.setShieldKeywords(current + k) }
        return true
    }

    fun removeKeyword(k: String) {
        val current = settings.value?.shieldKeywords.orEmpty()
        viewModelScope.launch { c.settings.setShieldKeywords(current - k) }
    }

    /** Returns false when the text is not a valid domain. */
    fun addDomain(raw: String): Boolean {
        val d = ShieldMatcher.normalizeDomain(raw) ?: return false
        val current = settings.value?.shieldDomains.orEmpty()
        viewModelScope.launch { c.settings.setShieldDomains(current + d) }
        return true
    }

    fun removeDomain(d: String) {
        val current = settings.value?.shieldDomains.orEmpty()
        viewModelScope.launch { c.settings.setShieldDomains(current - d) }
    }
}
