package com.mindpill.app.util

import androidx.core.app.NotificationCompat

/**
 * Android 16 "Live Updates" (promoted ongoing notifications), the platform's live-activity chip in
 * the status bar and on the lock screen; vendor shells such as Fluid Cloud build on the same
 * signal. Set through the framework's extras keys so it also works with this compileSdk; older
 * Android versions simply ignore them and show a normal ongoing notification.
 *
 * Promotion needs an ongoing, non-colourised notification with a title on a channel above
 * IMPORTANCE_MIN, plus the POST_PROMOTED_NOTIFICATIONS permission (declared in the manifest).
 * MediaStyle notifications aren't eligible: Calm audio uses a media session instead. Used only in
 * the Native island mode, so the phone's island never duplicates MindPill's overlay capsule.
 */
object LiveUpdates {
    private const val EXTRA_REQUEST_PROMOTED_ONGOING = "android.requestPromotedOngoing"
    private const val EXTRA_SHORT_CRITICAL_TEXT = "android.shortCriticalText"

    /** Requests promotion; [chipText] is the short status-bar chip text (a countdown shows itself). */
    fun promote(builder: NotificationCompat.Builder, chipText: String? = null): NotificationCompat.Builder {
        builder.setOngoing(true).setColorized(false)
        builder.extras.putBoolean(EXTRA_REQUEST_PROMOTED_ONGOING, true)
        chipText?.let { builder.extras.putCharSequence(EXTRA_SHORT_CRITICAL_TEXT, it.take(MAX_CHIP)) }
        return builder
    }

    private const val MAX_CHIP = 7
}
