package com.mindpill.app

import android.content.Intent
import android.os.Bundle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import com.mindpill.app.audio.CalmAudioService
import com.mindpill.app.clock.ClockActions
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.lifecycleScope
import com.mindpill.app.service.FloatingOverlayService
import com.mindpill.app.ui.MindPillRoot
import com.mindpill.app.diagnostics.FrameStats
import com.mindpill.app.util.RefreshRate
import com.mindpill.app.util.SystemChecks
import com.mindpill.app.widget.MindPillWidgetProvider
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    /** Incremented whenever a clock notification asks to open the Clock tab. */
    private var openClockRequest by mutableIntStateOf(0)
    private var openCalmRequest by mutableIntStateOf(0)
    private var openStudyRequest by mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        // Edge-to-edge now; MindPillRoot restyles the bar icons whenever Day/Night changes.
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        // Follow the phone's own refresh-rate setting (60 Hz to save battery, or 90/120/144/165/185):
        // MindPill no longer forces the fastest panel mode, which overrode a 60 Hz choice and made
        // the display switch modes on every resume.
        RefreshRate.followSystem(this)
        trackFrames()
        // Permission / admin / usage checks are binder calls: warm them on a background thread so
        // no screen ever makes one during a frame.
        lifecycleScope.launch { SystemChecks.prefetch(applicationContext) }
        handleIntent(intent)
        setContent { MindPillRoot(openClockRequest, openCalmRequest, openStudyRequest) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        if (intent?.getBooleanExtra(ClockActions.EXTRA_OPEN_CLOCK, false) == true) openClockRequest++
        if (intent?.getBooleanExtra(CalmAudioService.EXTRA_OPEN_CALM, false) == true) openCalmRequest++
        if (intent?.getBooleanExtra(EXTRA_OPEN_STUDY, false) == true) openStudyRequest++
    }

    override fun onStart() {
        super.onStart()
        LiveState.appInForeground.value = true
        lifecycleScope.launch {
            val s = appContainer.settings.current()
            if (s.pillEnabled && s.onboardingDone) FloatingOverlayService.start(this@MainActivity)
        }
    }

    /** Frame timings for Settings → Diagnostics (off the main thread, a few counters, no logging). */
    private fun trackFrames() {
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.N) return
        val thread = android.os.HandlerThread("mindpill-frames").apply { start() }
        val handler = android.os.Handler(thread.looper)
        window.addOnFrameMetricsAvailableListener({ _, metrics, _ ->
            if (metrics.getMetric(android.view.FrameMetrics.FIRST_DRAW_FRAME) == 1L) return@addOnFrameMetricsAvailableListener
            val total = metrics.getMetric(android.view.FrameMetrics.TOTAL_DURATION)
            val hz = FrameStats.refreshHz.coerceAtLeast(30f)
            val deadline = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
                metrics.getMetric(android.view.FrameMetrics.DEADLINE)
            } else {
                (1_000_000_000L / hz).toLong()
            }
            FrameStats.record(total, deadline)
        }, handler)
    }

    override fun onResume() {
        super.onResume()
        FrameStats.refreshHz = RefreshRate.currentHz(this)
    }

    override fun onStop() {
        LiveState.appInForeground.value = false
        // Back up what changed while you were in the app (signed in only, throttled).
        (application as MindPillApp).appScope.launch { runCatching { appContainer.auth.syncIfDue() } }
        MindPillWidgetProvider.requestUpdate(this)
        super.onStop()
    }

    companion object {
        /** Opens the Study Mode tab (from a study session's notification or Dynamic Island). */
        const val EXTRA_OPEN_STUDY = "open_study"
    }
}
