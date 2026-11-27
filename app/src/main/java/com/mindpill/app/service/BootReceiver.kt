package com.mindpill.app.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.mindpill.app.appContainer
import com.mindpill.app.widget.MindPillWidgetProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** Restores the floating pill and refreshes the widget after reboot or app update. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                if (context.appContainer.settings.current().pillEnabled) FloatingOverlayService.start(context)
                MindPillWidgetProvider.requestUpdate(context)
            } finally {
                pending.finish()
            }
        }
    }
}
