package com.mindpill.app

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.lifecycleScope
import com.mindpill.app.service.FloatingOverlayService
import com.mindpill.app.ui.MindPillRoot
import com.mindpill.app.ui.theme.MindPillTheme
import com.mindpill.app.widget.MindPillWidgetProvider
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        setContent { MindPillTheme { MindPillRoot() } }
    }

    override fun onStart() {
        super.onStart()
        lifecycleScope.launch {
            val s = appContainer.settings.current()
            if (s.pillEnabled && s.onboardingDone) FloatingOverlayService.start(this@MainActivity)
        }
    }

    override fun onStop() {
        MindPillWidgetProvider.requestUpdate(this)
        super.onStop()
    }
}
