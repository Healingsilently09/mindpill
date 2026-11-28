package com.mindpill.app.ui.screens

import androidx.compose.foundation.layout.*
import com.mindpill.app.widget.MindPillWidgetProvider
import com.mindpill.app.data.settings.AppSettings
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.Add
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mindpill.app.domain.MoodCalculator
import com.mindpill.app.ui.LongVideoToday
import com.mindpill.app.ui.TodayViewModel
import com.mindpill.app.domain.LongVideoPolicy
import com.mindpill.app.domain.StatsAggregator
import com.mindpill.app.ui.theme.MindMotion
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.material.icons.rounded.SmartDisplay
import com.mindpill.app.ui.components.*
import com.mindpill.app.ui.containerViewModel
import com.mindpill.app.ui.theme.MindColors
import com.mindpill.app.ui.theme.color
import com.mindpill.app.util.Permissions
import java.time.format.DateTimeFormatter

private val DATE_FORMAT = DateTimeFormatter.ofPattern("EEEE, MMM d")
private val TIME_FORMAT = DateTimeFormatter.ofPattern("h:mm a")

@Composable
fun TodayScreen(onSettings: () -> Unit, onSetup: () -> Unit, onOpenCalm: () -> Unit = {}) {
    val vm = containerViewModel { TodayViewModel(it) }
    val s by vm.state.collectAsStateWithLifecycle()
    val long by vm.longVideo.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var trackingOn by remember { mutableStateOf(true) }
    LifecycleResumeEffect(Unit) {
        trackingOn = Permissions.isAccessibilityEnabled(context)
        onPauseOrDispose { }
    }
    val gate = rememberStrictGate(s.strictLock)
    var editingLimit by remember { mutableStateOf(false) }
    // Lowering is instant; raising goes through Strict Lock (and the PIN, if one is set).
    val applyLimit: (Int) -> Unit = { v ->
        val target = v.coerceIn(AppSettings.MIN_LIMIT, AppSettings.MAX_LIMIT)
        val commit = { vm.setDailyLimit(target) { MindPillWidgetProvider.requestUpdate(context) } }
        when {
            target > s.limit -> gate.request("Raise your daily limit to $target") { commit() }
            target < s.limit -> commit()
        }
    }
    if (editingLimit) {
        LimitEditorDialog(
            limit = s.limit,
            atLimitEnabled = s.atLimitEnabled,
            onApply = applyLimit,
            onAtLimit = { on -> if (on) vm.setAtLimit(true) else gate.request("Turn off At My Limit") { vm.setAtLimit(false) } },
            onDismiss = { editingLimit = false },
        )
    }
    val mood = MoodCalculator.moodFor(s.count, s.limit)
    val status = MoodCalculator.statusFor(mood)
    val left = MoodCalculator.remaining(s.count, s.limit)

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        ScreenHeader("Today", s.today.format(DATE_FORMAT), onSettings)

        if (!trackingOn) {
            MindCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.WarningAmber, null, tint = MindColors.Caution)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text("Tracking is paused", style = MaterialTheme.typography.titleMedium)
                        Text("Turn on MindPill's Accessibility service to count Reels & Shorts.", style = MaterialTheme.typography.bodySmall, color = MindColors.TextSecondary)
                    }
                }
                Spacer(Modifier.height(12.dp))
                Button(onClick = onSetup, modifier = Modifier.fillMaxWidth()) { Text("Finish setup") }
            }
        }

        MindCard {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                ProgressRing(fraction = MoodCalculator.fraction(s.count, s.limit), color = status.color()) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("${s.count}", style = MaterialTheme.typography.displayLarge, fontWeight = FontWeight.Bold, color = MindColors.TextPrimary)
                        Text(
                            if (left > 0) "$left left of ${s.limit}" else "Limit of ${s.limit} reached",
                            style = MaterialTheme.typography.bodyMedium,
                            color = status.color(),
                        )
                        Text("reels & shorts today", style = MaterialTheme.typography.bodySmall, color = MindColors.TextMuted)
                    }
                }
                Spacer(Modifier.height(16.dp))
                StreakBadge(s.streak)
                Spacer(Modifier.height(10.dp))
                QuickLimitControl(
                    limit = s.limit,
                    onLower = { applyLimit(s.limit - 1) },
                    onRaise = { applyLimit(s.limit + 1) },
                    onEdit = { editingLimit = true },
                )
            }
        }

        MindCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                BrainMascot(mood, size = 110.dp)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    SectionLabel("Brain mood")
                    Text(mood.label, style = MaterialTheme.typography.headlineSmall, color = status.color())
                    Text(mood.message, style = MaterialTheme.typography.bodyMedium, color = MindColors.TextSecondary)
                }
            }
        }

        if (s.decision.blocked) {
            MindCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Lock, null, tint = MindColors.Accent)
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text("Locked now · ${s.decision.reason?.title}", style = MaterialTheme.typography.titleMedium, color = MindColors.Accent)
                        val until = s.decision.until?.format(TIME_FORMAT)
                        Text(
                            listOfNotNull(s.decision.detail, until?.let { "until $it" }).joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall,
                            color = MindColors.TextSecondary,
                        )
                    }
                }
            }
        }

        MindCard {
            ToggleRow(
                icon = Icons.Rounded.Lock,
                title = "Lock Reels & Shorts",
                subtitle = if (s.manualLock) "Locked until you switch it off" else "Instantly block both feeds",
                checked = s.manualLock,
                onCheckedChange = { on ->
                    if (on) vm.setManualLock(true) else gate.request("Unlock Reels & Shorts") { vm.setManualLock(false) }
                },
            )
        }

        LongVideoCard(long)

        CalmEntryCard(onOpenCalm)

        Text(
            "Private by design · works 100% offline",
            style = MaterialTheme.typography.bodySmall,
            color = MindColors.TextMuted,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp),
        )
    }
}

/** Deep-dive (regular YouTube video) time today, tracked separately from the Reels & Shorts count. */
@Composable
private fun LongVideoCard(long: LongVideoToday) {
    val fraction = LongVideoPolicy.fraction(long.limitMinutes, long.watchedMs)
    val over = long.limitEnabled && fraction >= 1f
    val color = when {
        !long.limitEnabled -> MindColors.Accent
        over -> MindColors.Over
        fraction >= 0.8f -> MindColors.Caution
        else -> MindColors.Good
    }
    val progress by animateFloatAsState(fraction.coerceIn(0f, 1f), MindMotion.calm(0.001f), label = "long")
    MindCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.SmartDisplay, null, tint = MindColors.YouTube)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                SectionLabel("Long videos · deep dive", Modifier.padding(bottom = 0.dp))
                Text(StatsAggregator.formatDuration(long.watchedMs), style = MaterialTheme.typography.headlineSmall, color = color)
            }
            Text(
                when {
                    !long.limitEnabled -> "No limit set"
                    over -> "Limit reached"
                    else -> "${StatsAggregator.formatDuration(LongVideoPolicy.remainingMs(long.limitMinutes, long.watchedMs))} left of ${long.limitMinutes}m"
                },
                style = MaterialTheme.typography.bodySmall,
                color = MindColors.TextSecondary,
            )
        }
        if (long.limitEnabled) {
            Spacer(Modifier.height(12.dp))
            LinearProgressIndicator(
                progress = { progress },
                modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)),
                color = color,
                trackColor = MindColors.Track,
                drawStopIndicator = {},
            )
        }
    }
}

/** Daily reel limit at a glance: −/+ steps right under the streak, tap the value for presets. */
@Composable
private fun QuickLimitControl(limit: Int, onLower: () -> Unit, onRaise: () -> Unit, onEdit: () -> Unit) {
    Row(
        Modifier.glass(RoundedCornerShape(50), elevation = 0.dp).padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onLower, enabled = limit > AppSettings.MIN_LIMIT, modifier = Modifier.size(36.dp)) {
            Icon(Icons.Rounded.Remove, "Lower daily limit", Modifier.size(18.dp))
        }
        Row(
            Modifier.clip(RoundedCornerShape(50)).clickable(onClickLabel = "Edit daily limit", onClick = onEdit).padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Rounded.Tune, null, Modifier.size(16.dp), tint = MindColors.Accent)
            Spacer(Modifier.width(6.dp))
            Text("Limit $limit / day", style = MaterialTheme.typography.labelLarge, color = MindColors.TextPrimary)
        }
        IconButton(onClick = onRaise, enabled = limit < AppSettings.MAX_LIMIT, modifier = Modifier.size(36.dp)) {
            Icon(Icons.Rounded.Add, "Raise daily limit", Modifier.size(18.dp))
        }
    }
}

@Composable
private fun LimitEditorDialog(
    limit: Int,
    atLimitEnabled: Boolean,
    onApply: (Int) -> Unit,
    onAtLimit: (Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MindColors.GlassStrong,
        title = {
            DialogBackdropBlur()
            Text("Daily reel limit")
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                DailyLimitPicker(current = limit, parse = AppSettings::parseDailyLimit, onApply = onApply)
                ToggleRow(Icons.Rounded.Speed, "At My Limit", "Auto-lock Reels & Shorts at $limit", atLimitEnabled, onAtLimit)
                Text("Raising the limit or turning auto-lock off follows your Strict Lock and PIN.", style = MaterialTheme.typography.bodySmall, color = MindColors.TextSecondary)
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } },
    )
}

/** Entry point to the offline Focus & Calm audio. */
@Composable
private fun CalmEntryCard(onOpen: () -> Unit) {
    MindCard(Modifier.clip(CardShape).clickable(onClick = onOpen)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("🎧", style = MaterialTheme.typography.headlineMedium)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text("Focus & Calm", style = MaterialTheme.typography.titleMedium)
                Text("Gentle tones and nature sounds, fully offline", style = MaterialTheme.typography.bodySmall, color = MindColors.TextSecondary)
            }
            Icon(Icons.Rounded.ChevronRight, null, tint = MindColors.TextSecondary)
        }
    }
}
