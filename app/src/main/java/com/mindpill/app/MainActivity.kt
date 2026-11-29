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
        // Highest refresh rate from the very first frame (90/120/144/165/185 Hz panels).
        RefreshRate.apply(this)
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

    override fun onResume() {
        super.onResume()
        RefreshRate.apply(this)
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
