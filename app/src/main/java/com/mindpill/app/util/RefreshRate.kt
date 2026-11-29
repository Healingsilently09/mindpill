package com.mindpill.app.util

import android.app.Activity
import android.os.Build
import android.view.Display

/** MindPill's window and the display refresh rate. */
object RefreshRate {

    /**
     * Leaves the refresh rate to the phone: whatever you chose in Display settings (60 Hz to save
     * battery, or 90/120/144/165/185 Hz, or adaptive) is what MindPill runs at. Clears any mode
     * an older version requested.
     */
    fun followSystem(activity: Activity) {
        val window = activity.window
        val lp = window.attributes
        if (lp.preferredDisplayModeId != 0 || lp.preferredRefreshRate != 0f) {
            lp.preferredDisplayModeId = 0
            lp.preferredRefreshRate = 0f
            window.attributes = lp
        }
    }

    /** The display's current refresh rate (for the Diagnostics report). */
    fun currentHz(activity: Activity): Float = currentDisplay(activity)?.refreshRate ?: 60f

    /** Never throws: some builds refuse a display lookup before the window is attached. */
    private fun currentDisplay(activity: Activity): Display? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching { activity.display }.getOrNull()?.let { return it }
        }
        @Suppress("DEPRECATION")
        return runCatching { activity.windowManager.defaultDisplay }.getOrNull()
    }
}
