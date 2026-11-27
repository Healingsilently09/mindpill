package com.mindpill.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.lifecycleScope
import com.mindpill.app.service.FloatingOverlayService
import com.mindpill.app.ui.MindPillRoot
import com.mindpill.app.util.RefreshRate
import com.mindpill.app.widget.MindPillWidgetProvider
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        // Edge-to-edge now; MindPillRoot restyles the bar icons whenever Day/Night changes.
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent { MindPillRoot() }
    }

    override fun onStart() {
        super.onStart()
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
        MindPillWidgetProvider.requestUpdate(this)
        super.onStop()
    }
}
