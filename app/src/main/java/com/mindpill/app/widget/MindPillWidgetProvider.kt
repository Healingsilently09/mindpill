package com.mindpill.app.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import androidx.core.content.ContextCompat
import com.mindpill.app.MainActivity
import com.mindpill.app.R
import com.mindpill.app.appContainer
import com.mindpill.app.domain.MoodCalculator
import com.mindpill.app.domain.StreakCalculator
import com.mindpill.app.domain.UsageStatus
import com.mindpill.app.service.FloatingOverlayService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.time.LocalDate

/** 2x2 home-screen widget: count / limit, what's left, streak, mood-coloured card and mascot. */
class MindPillWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(context: Context, manager: AppWidgetManager, appWidgetIds: IntArray) {
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val views = buildViews(context)
                appWidgetIds.forEach { manager.updateAppWidget(it, views) }
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        suspend fun buildViews(context: Context): RemoteViews {
            val container = context.appContainer
            val settings = container.settings.current()
            val today = LocalDate.now()
            val totals = container.usage.dayTotals()
            val count = totals[today] ?: 0
            val limit = settings.dailyLimit
            val firstDay = if (settings.firstUseEpochDay >= 0) LocalDate.ofEpochDay(settings.firstUseEpochDay) else today
            val streak = StreakCalculator.current(totals, limit, today, firstDay)
            val mood = MoodCalculator.moodFor(count, limit)
            val status = MoodCalculator.statusFor(mood)
            val left = MoodCalculator.remaining(count, limit)

            return RemoteViews(context.packageName, R.layout.widget_mindpill).apply {
                setInt(R.id.widget_root, "setBackgroundResource", backgroundFor(status))
                setImageViewResource(R.id.widget_brain, FloatingOverlayService.brainRes(mood))
                setTextViewText(R.id.widget_count, "$count / $limit")
                setTextColor(R.id.widget_count, ContextCompat.getColor(context, FloatingOverlayService.statusColor(status)))
                setTextViewText(R.id.widget_left, if (left > 0) "$left left today" else "Limit reached")
                setTextViewText(R.id.widget_streak, "🔥 $streak-day streak")
                setOnClickPendingIntent(
                    R.id.widget_root,
                    PendingIntent.getActivity(
                        context, 1,
                        Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                    ),
                )
            }
        }

        private fun backgroundFor(status: UsageStatus): Int = when (status) {
            UsageStatus.GOOD -> R.drawable.widget_bg_good
            UsageStatus.CAUTION -> R.drawable.widget_bg_caution
            UsageStatus.OVER -> R.drawable.widget_bg_over
        }

        /** Asks every placed MindPill widget to refresh. */
        fun requestUpdate(context: Context) {
            val manager = AppWidgetManager.getInstance(context) ?: return
            val ids = manager.getAppWidgetIds(ComponentName(context, MindPillWidgetProvider::class.java))
            if (ids.isEmpty()) return
            context.sendBroadcast(
                Intent(context, MindPillWidgetProvider::class.java)
                    .setAction(AppWidgetManager.ACTION_APPWIDGET_UPDATE)
                    .putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, ids),
            )
        }
    }
}
