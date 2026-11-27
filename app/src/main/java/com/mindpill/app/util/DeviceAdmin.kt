package com.mindpill.app.util

import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import com.mindpill.app.service.MindPillDeviceAdminReceiver

/** Uninstall Protection via a policy-free device admin. */
object DeviceAdmin {

    fun component(context: Context) = ComponentName(context, MindPillDeviceAdminReceiver::class.java)

    fun isActive(context: Context): Boolean =
        context.getSystemService(DevicePolicyManager::class.java)?.isAdminActive(component(context)) == true

    /** The system prompt that asks the user to activate MindPill as a device admin. */
    fun enableIntent(context: Context): Intent =
        Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN)
            .putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, component(context))
            .putExtra(
                DevicePolicyManager.EXTRA_ADD_EXPLANATION,
                "Uninstall Protection stops MindPill from being removed on impulse. MindPill uses no admin " +
                    "powers: it cannot wipe, lock or control your phone. Turn it off any time in MindPill's Settings.",
            )

    /** Deactivates the admin so MindPill can be uninstalled normally again. */
    fun disable(context: Context) {
        val dpm = context.getSystemService(DevicePolicyManager::class.java) ?: return
        val cn = component(context)
        if (dpm.isAdminActive(cn)) dpm.removeActiveAdmin(cn)
    }
}
