package com.mindpill.app.service

import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.mindpill.app.LiveState
import com.mindpill.app.MainActivity
import com.mindpill.app.R
import com.mindpill.app.appContainer
import com.mindpill.app.audio.CalmAudio
import com.mindpill.app.audio.CalmAudioService
import com.mindpill.app.clock.ClockActions
import com.mindpill.app.clock.TimerEngine
import com.mindpill.app.domain.clock.TimerStatus
import com.mindpill.app.domain.island.IslandActivity
import com.mindpill.app.domain.island.IslandModel
import com.mindpill.app.domain.island.IslandPolicy
import com.mindpill.app.domain.island.ScreenBox
import com.mindpill.app.data.settings.IslandMode
import android.os.Build
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import com.mindpill.app.util.Permissions
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Drives the [DynamicIslandWindow] from live app state: habit timers / focus sessions and Focus &
 * Calm audio. Purely event-driven (flows), plus a once-a-second tick only while a running
 * countdown is on screen. Nothing exists while nothing is active. Main thread only.
 */
object DynamicIsland {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val handler = Handler(Looper.getMainLooper())
    private var window: DynamicIslandWindow? = null
    private var model: IslandModel? = null
    private var pill: ScreenBox? = null
    private var installed = false
    private lateinit var app: Context

    private val _mode = MutableStateFlow(IslandMode.defaultFor(Build.VERSION.SDK_INT))

    /**
     * The chosen island mode, readable synchronously by notification builders: NATIVE asks for
     * Live Updates / media-session surfaces, OVERLAY and OFF keep notifications plain so the
     * phone's own island never duplicates (or overlaps) MindPill's capsule.
     */
    val mode: StateFlow<IslandMode> = _mode.asStateFlow()

    private val tick = object : Runnable {
        override fun run() {
            render()
            if (shouldTick()) handler.postDelayed(this, 1_000L - System.currentTimeMillis() % 1_000L)
        }
    }

    /** Called once from Application.onCreate. */
    fun install(context: Context) {
        if (installed) return
        installed = true
        app = context.applicationContext
        scope.launch {
            app.appContainer.settings.settings.map { it.islandMode }.distinctUntilChanged().collect { _mode.value = it }
        }
        // The overlay capsule exists only in OVERLAY mode.
        val enabled = mode.map { it == IslandMode.OVERLAY }.distinctUntilChanged()
        val audio = CalmAudio.state.map { s ->
            if (s.hasSound && (s.playing || s.paused)) IslandActivity.Audio(s.title, s.emoji, s.playing) else null
        }.distinctUntilChanged()
        scope.launch {
            combine(enabled, LiveState.appInForeground, TimerEngine.timers, audio) { on, fg, timers, a ->
                IslandPolicy.model(on, fg, timers, a)
            }.distinctUntilChanged().collect(::apply)
        }
        // The audio timeline changed (play, pause, seek, new sound, loop wrap): redraw once.
        scope.launch { CalmAudio.progress.collect { if (model != null) restartTicks() } }
        // Stay clear of the Reels/Shorts Brain Pill wherever it is parked.
        scope.launch {
            LiveState.pillBounds.collect { r ->
                pill = r?.let { ScreenBox(it.left, it.top, it.right, it.bottom) }
                window?.avoid(pill)
            }
        }
    }

    private fun apply(next: IslandModel?) {
        model = next
        handler.removeCallbacks(tick)
        if (next == null || !Permissions.canDrawOverlays(app)) {
            window?.hide()
            return
        }
        val w = window ?: DynamicIslandWindow(app, Controls).also { window = it }
        w.avoid(pill)
        val content = contentFor(next)
        if (w.isShowing) w.update(content) else w.show(content)
        if (shouldTick()) handler.post(tick)
    }

    /** A visible countdown, or the expanded scrub bar of playing audio: once a second, else never. */
    private fun shouldTick(): Boolean {
        val m = model ?: return false
        if (IslandPolicy.needsTicks(m)) return true
        val audio = m.primary as? IslandActivity.Audio ?: return false
        return audio.playing && window?.isExpanded == true && CalmAudio.progress.value != null
    }

    private fun restartTicks() {
        handler.removeCallbacks(tick)
        if (shouldTick()) handler.post(tick) else render()
    }

    private fun render() {
        val m = model ?: return
        window?.update(contentFor(m))
    }

    private fun contentFor(m: IslandModel): DynamicIslandWindow.Content {
        val now = System.currentTimeMillis()
        val secondaryAudio = m.secondary as? IslandActivity.Audio
        return when (val p = m.primary) {
            is IslandActivity.Timer -> DynamicIslandWindow.Content(
                emoji = p.timer.emoji,
                title = p.timer.label + if (p.others > 0) " +${p.others}" else "",
                detail = IslandPolicy.timerText(p.timer, now),
                // Study sessions can't be paused; their controls open Study Mode (Strict Lock applies there).
                primaryIcon = when {
                    p.timer.isStudy -> R.drawable.ic_island_music
                    p.timer.status == TimerStatus.RUNNING -> R.drawable.ic_island_pause
                    else -> R.drawable.ic_island_play
                },
                primaryLabel = when {
                    p.timer.isStudy -> "Open Study Mode"
                    p.timer.status == TimerStatus.RUNNING -> "Pause ${p.timer.label}"
                    else -> "Resume ${p.timer.label}"
                },
                secondaryEmoji = secondaryAudio?.let { if (it.playing) "${it.emoji}♪" else it.emoji },
                secondaryIcon = secondaryAudio?.let { if (it.playing) R.drawable.ic_island_pause else R.drawable.ic_island_music },
                secondaryLabel = secondaryAudio?.let { if (it.playing) "Pause ${it.title}" else "Play ${it.title}" },
            )
            is IslandActivity.Audio -> {
                val progress = CalmAudio.progress.value
                val elapsedNow = SystemClock.elapsedRealtime()
                DynamicIslandWindow.Content(
                    emoji = p.emoji,
                    title = p.title,
                    detail = if (p.playing) "♪ Playing" else "Paused",
                    primaryIcon = if (p.playing) R.drawable.ic_island_pause else R.drawable.ic_island_play,
                    primaryLabel = if (p.playing) "Pause ${p.title}" else "Play ${p.title}",
                    trackButtons = true,
                    progress = progress?.fractionAt(elapsedNow),
                    elapsed = progress?.let { clock(it.positionAt(elapsedNow)) }.orEmpty(),
                    total = progress?.let { clock(it.durationMs) }.orEmpty(),
                )
            }
        }
    }

    private object Controls : DynamicIslandWindow.Listener {
        override fun onPrimaryAction() {
            when (val p = model?.primary) {
                is IslandActivity.Timer -> if (p.timer.isStudy) {
                    openStudy()
                } else if (p.timer.status == TimerStatus.RUNNING) {
                    TimerEngine.pause(app, p.timer.id)
                } else {
                    TimerEngine.resume(app, p.timer.id)
                }
                is IslandActivity.Audio -> toggleAudio(p)
                null -> Unit
            }
        }

        override fun onStop() {
            when (val p = model?.primary) {
                is IslandActivity.Timer -> if (p.timer.isStudy) openStudy() else TimerEngine.remove(app, p.timer.id)
                is IslandActivity.Audio -> CalmAudio.stop()
                null -> Unit
            }
        }

        override fun onSecondaryAction() {
            (model?.secondary as? IslandActivity.Audio)?.let(::toggleAudio)
        }

        override fun onPrevious() = CalmAudio.previous(app)

        override fun onNext() = CalmAudio.next(app)

        override fun onSeek(fraction: Float) {
            val duration = CalmAudio.progress.value?.durationMs ?: return
            CalmAudio.seekTo((duration * fraction).toLong())
        }

        override fun onExpandedChanged(expanded: Boolean) = restartTicks()

        override fun onOpenApp() {
            val calm = model?.primary is IslandActivity.Audio
            app.startActivity(
                Intent(app, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    .putExtra(if (calm) CalmAudioService.EXTRA_OPEN_CALM else ClockActions.EXTRA_OPEN_CLOCK, true),
            )
        }

        private fun openStudy() {
            app.startActivity(
                Intent(app, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    .putExtra(MainActivity.EXTRA_OPEN_STUDY, true),
            )
        }

        private fun toggleAudio(a: IslandActivity.Audio) {
            if (a.playing) CalmAudio.pause() else CalmAudio.play(app)
        }
    }

    private fun clock(ms: Long): String {
        val total = (ms.coerceAtLeast(0) / 1000)
        return "${total / 60}:${(total % 60).toString().padStart(2, '0')}"
    }
}
