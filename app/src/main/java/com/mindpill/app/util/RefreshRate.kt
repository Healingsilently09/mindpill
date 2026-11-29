package com.mindpill.app.util

import android.app.Activity
import android.os.Build
import android.os.PowerManager
import android.view.Display

/**
 * Asks for the display's fastest refresh rate (e.g. 90/120/144/165/185 Hz) at the current
 * resolution while MindPill is in the foreground, so spring animations render at full fluidity.
 * Falls back to the system default (mode 0) in Battery Saver, and never changes resolution.
 * Applies only to MindPill's own window; the system restores its policy when the app leaves.
 */
object RefreshRate {

    fun apply(activity: Activity) {
        val display = currentDisplay(activity) ?: return
        val powerSave = activity.getSystemService(PowerManager::class.java)?.isPowerSaveMode == true
        val mode = if (powerSave) null else fastestMode(display)
        val window = activity.window
        val lp = window.attributes
        val modeId = mode?.modeId ?: 0
        val rate = mode?.refreshRate ?: 0f
        // Both hints: the mode id picks the panel mode, the rate keeps vendors' frame-rate
        // policies (which may ignore the mode id) from dropping back to 60 Hz while we animate.
        if (lp.preferredDisplayModeId != modeId || lp.preferredRefreshRate != rate) {
            lp.preferredDisplayModeId = modeId
            lp.preferredRefreshRate = rate
            window.attributes = lp
        }
    }

    private fun fastestMode(display: Display): Display.Mode? {
        val current = display.mode
        return display.supportedModes
            .filter { it.physicalWidth == current.physicalWidth && it.physicalHeight == current.physicalHeight }
            .maxByOrNull { it.refreshRate }
    }

    /** Never throws: some builds refuse a display lookup before the window is attached. */
    private fun currentDisplay(activity: Activity): Display? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching { activity.display }.getOrNull()?.let { return it }
        }
        @Suppress("DEPRECATION")
        return runCatching { activity.windowManager.defaultDisplay }.getOrNull()
    }
}
