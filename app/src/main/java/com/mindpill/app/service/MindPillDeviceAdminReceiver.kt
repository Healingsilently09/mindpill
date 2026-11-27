package com.mindpill.app.service

import android.app.admin.DeviceAdminReceiver
import android.content.Context
import android.content.Intent

/**
 * Uninstall Protection. Declares no device policies (no wipe, lock or password control); being an
 * active device admin only makes Android refuse to uninstall MindPill until the user turns this off,
 * which they can always do from MindPill's Settings or from the system's Device admin apps screen.
 */
class MindPillDeviceAdminReceiver : DeviceAdminReceiver() {
    override fun onDisableRequested(context: Context, intent: Intent): CharSequence =
        "Turning off Uninstall Protection lets MindPill be uninstalled. Your limits and locks stay as they are until then."
}
