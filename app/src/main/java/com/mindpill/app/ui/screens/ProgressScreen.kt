@file:OptIn(ExperimentalMaterial3Api::class)

package com.mindpill.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mindpill.app.domain.DayResult
import com.mindpill.app.domain.Platform
import com.mindpill.app.domain.StatsAggregator
import com.mindpill.app.domain.StreakCalculator
import com.mindpill.app.ui.ProgressMode
import com.mindpill.app.ui.ProgressState
import com.mindpill.app.ui.ProgressViewModel
import com.mindpill.app.ui.components.*
import com.mindpill.app.ui.containerViewModel
import com.mindpill.app.ui.theme.MindColors
import com.mindpill.app.util.Permissions
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val DAY_FORMAT = DateTimeFormatter.ofPattern("EEE, MMM d")
private val SHORT_FORMAT = DateTimeFormatter.ofPattern("MMM d")
private val WEEK_LETTERS = listOf("M", "T", "W", "T", "F", "S", "S")

@Composable
fun ProgressScreen(onSettings: () -> Unit) {
    val vm = containerViewModel { ProgressViewModel(it) }
    val s by vm.state.collectAsStateWithLifecycle()

    MindScreen("Progress", "See your patterns, without judgement", onSettings = onSettings) {
        item("pr1") {
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                ProgressMode.entries.forEachIndexed { i, m ->
                    SegmentedButton(
                        selected = s.mode == m,
                        onClick = { vm.setMode(m) },
                        shape = SegmentedButtonDefaults.itemShape(i, ProgressMode.entries.size),
                        colors = SegmentedButtonDefaults.colors(
                            activeContainerColor = MindColors.Amber,
                            activeContentColor = MindColors.OnAmber,
                            inactiveContainerColor = Color.Transparent,
                            inactiveContentColor = MindColors.TextPrimary,
                        ),
                    ) { Text(if (m == ProgressMode.DAILY) "Daily" else "Weekly") }
                }
            }
        }
        item("pr2") {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { vm.shift(false) }) { Icon(Icons.AutoMirrored.Rounded.KeyboardArrowLeft, "Previous") }
                Text(periodLabel(s), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                IconButton(onClick = { vm.shift(true) }, enabled = s.canGoForward) { Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, "Next") }
            }
        }
        item("pr3") {
            MindCard {
                SectionLabel(if (s.mode == ProgressMode.DAILY) "Reels by hour" else "Reels by day")
                BarChart(s.bars, highlight = s.highlight)
                if (s.mode == ProgressMode.DAILY) {
                    AxisLabels(listOf("12a", "6a", "12p", "6p", "12a"))
                } else {
                    AxisLabels(WEEK_LETTERS, spread = false)
                }
            }
        }
        // Three separate systems: Reels and Shorts are counted against their own limits, long
        // videos are timed against theirs.
        item("pr4") {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Platform.entries.forEach { p ->
                    val n = s.count(p)
                    StatCard(
                        p.feedName,
                        "$n",
                        if (s.mode == ProgressMode.DAILY) "limit ${s.limit(p)}" else "avg ${n / 7}/day · limit ${s.limit(p)}",
                        Modifier.weight(1f),
                    )
                }
            }
        }
        item("pr5") {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                StatCard("Short-video time", StatsAggregator.formatDuration(s.watchMs), "Reels & Shorts", Modifier.weight(1f))
                StatCard("Long videos", StatsAggregator.formatDuration(s.longWatchMs), "YouTube, timed apart", Modifier.weight(1f))
            }
        }
        item("pr6") {
            MindCard {
                SectionLabel("Instagram vs YouTube")
                val ig = s.byPlatform[Platform.INSTAGRAM] ?: 0
                val yt = s.byPlatform[Platform.YOUTUBE] ?: 0
                val total = (ig + yt).coerceAtLeast(1)
                Row(Modifier.fillMaxWidth().height(12.dp).clip(RoundedCornerShape(6.dp)).background(MindColors.Track)) {
                    if (ig > 0) Box(Modifier.weight(ig.toFloat() / total).fillMaxHeight().background(MindColors.Instagram))
                    if (yt > 0) Box(Modifier.weight(yt.toFloat() / total).fillMaxHeight().background(MindColors.YouTube.copy(alpha = 0.8f)))
                }
                Spacer(Modifier.height(12.dp))
                PlatformRow(Platform.INSTAGRAM, MindColors.Instagram, ig, s.watchByPlatform[Platform.INSTAGRAM] ?: 0, s)
                PlatformRow(Platform.YOUTUBE, MindColors.YouTube, yt, s.watchByPlatform[Platform.YOUTUBE] ?: 0, s)
            }
        }
        item("pr7") {
            MindCard {
                SectionLabel("7-day streak")
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    s.week.forEachIndexed { i, (_, r) ->
                        val (fill, border, text) = when (r) {
                            DayResult.SUCCESS -> Triple(MindColors.Good, MindColors.Good, MindColors.OnStatus)
                            DayResult.TODAY_ON_TRACK -> Triple(null, MindColors.Good, MindColors.Good)
                            DayResult.FAILED -> Triple(MindColors.Over, MindColors.Over, MindColors.OnStatus)
                            DayResult.TODAY_OVER -> Triple(null, MindColors.Over, MindColors.Over)
                            DayResult.FUTURE, DayResult.NOT_TRACKED -> Triple(null, MindColors.Outline, MindColors.TextMuted)
                        }
                        DayCircle(WEEK_LETTERS[i], fill, border, text)
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text("Green = stayed within your limit", style = MaterialTheme.typography.bodySmall, color = MindColors.TextMuted)
            }
        }
    }
}

private fun periodLabel(s: ProgressState): String = when (s.mode) {
    ProgressMode.DAILY -> when (s.anchor) {
        s.today -> "Today"
        s.today.minusDays(1) -> "Yesterday"
        else -> s.anchor.format(DAY_FORMAT)
    }
    ProgressMode.WEEKLY -> {
        val week = StreakCalculator.weekOf(s.anchor)
        if (s.today in week) "This week" else "${week.first().format(SHORT_FORMAT)} – ${week.last().format(SHORT_FORMAT)}"
    }
}

@Composable
private fun StatCard(title: String, value: String, caption: String, modifier: Modifier) {
    MindCard(modifier, contentPadding = 16.dp) {
        Text(title.uppercase(), style = MaterialTheme.typography.labelSmall, color = MindColors.Accent)
        Spacer(Modifier.height(6.dp))
        Text(value, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        Text(caption, style = MaterialTheme.typography.bodySmall, color = MindColors.TextSecondary)
    }
}

@Composable
private fun PlatformRow(p: Platform, color: Color, count: Int, watchMs: Long, s: ProgressState) {
    val context = LocalContext.current
    // Usage stats are a binder query: read them on a background thread, never during a frame.
    val appTime by produceState<Long?>(null, p, s.anchor, s.mode, s.totalReels) {
        value = if (s.mode != ProgressMode.DAILY) null else withContext(Dispatchers.IO) {
            val zone = ZoneId.systemDefault()
            val start = s.anchor.atStartOfDay(zone).toInstant().toEpochMilli()
            val end = s.anchor.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
            Permissions.foregroundTimeMs(context, p.packageName, start, end)
        }
    }
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(10.dp).clip(RoundedCornerShape(5.dp)).background(color))
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text("${p.displayName} ${p.surfaceName}", style = MaterialTheme.typography.bodyMedium)
            if (appTime != null) {
                Text("App open ${StatsAggregator.formatDuration(appTime ?: 0L)}", style = MaterialTheme.typography.bodySmall, color = MindColors.TextMuted)
            }
        }
        Text("$count", style = MaterialTheme.typography.titleMedium)
        Text("  ·  ${StatsAggregator.formatDuration(watchMs)}", style = MaterialTheme.typography.bodySmall, color = MindColors.TextSecondary)
    }
}
