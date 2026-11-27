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
        val target = if (powerSave) 0 else fastestModeId(display)
        val window = activity.window
        val lp = window.attributes
        if (lp.preferredDisplayModeId != target) {
            lp.preferredDisplayModeId = target
            window.attributes = lp
        }
    }

    private fun fastestModeId(display: Display): Int {
        val current = display.mode
        return display.supportedModes
            .filter { it.physicalWidth == current.physicalWidth && it.physicalHeight == current.physicalHeight }
            .maxByOrNull { it.refreshRate }
            ?.modeId ?: 0
    }

    private fun currentDisplay(activity: Activity): Display? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            activity.display
        } else {
            @Suppress("DEPRECATION")
            activity.windowManager.defaultDisplay
        }
}
