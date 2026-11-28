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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mindpill.app.domain.MoodCalculator
import com.mindpill.app.ui.FeedToday
import com.mindpill.app.ui.LongVideoToday
import com.mindpill.app.domain.Platform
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
import com.mindpill.app.util.SystemChecks
import com.mindpill.app.util.rememberSystemCheck
import java.time.format.DateTimeFormatter

private val DATE_FORMAT = DateTimeFormatter.ofPattern("EEEE, MMM d")
private val TIME_FORMAT = DateTimeFormatter.ofPattern("h:mm a")

@Composable
fun TodayScreen(onSettings: () -> Unit, onSetup: () -> Unit, onOpenCalm: () -> Unit = {}) {
    val vm = containerViewModel { TodayViewModel(it) }
    val s by vm.state.collectAsStateWithLifecycle()
    val long by vm.longVideo.collectAsStateWithLifecycle()
    val context = LocalContext.current
    // Read off the main thread on every resume; defaults to "on" so the warning never flashes.
    val trackingOn by rememberSystemCheck(SystemChecks.ACCESSIBILITY, default = true)
    val gate = rememberStrictGate(s.strictLock)
    var editing by remember { mutableStateOf<Platform?>(null) }
    // Lowering is instant; raising goes through Strict Lock (and the PIN, if one is set).
    val applyLimit: (Platform, Int) -> Unit = { platform, v ->
        val current = s.feed(platform).limit
        val target = v.coerceIn(AppSettings.MIN_LIMIT, AppSettings.MAX_LIMIT)
        val commit = { vm.setLimit(platform, target) { MindPillWidgetProvider.requestUpdate(context) } }
        when {
            target > current -> gate.request("Raise your ${platform.feedName} limit to $target") { commit() }
            target < current -> commit()
        }
    }
    editing?.let { platform ->
        LimitEditorDialog(
            platform = platform,
            limit = s.feed(platform).limit,
            atLimitEnabled = s.atLimitEnabled,
            onApply = { applyLimit(platform, it) },
            onAtLimit = { on -> if (on) vm.setAtLimit(true) else gate.request("Turn off At My Limit") { vm.setAtLimit(false) } },
            onDismiss = { editing = null },
        )
    }
    val mood = MoodCalculator.moodForFraction(s.worstFraction)
    val status = MoodCalculator.statusFor(mood)

    MindScreen("Today", s.today.format(DATE_FORMAT), onSettings = onSettings) {
        if (!trackingOn) item("tracking") {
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

        // Three independent systems: Instagram Reels, YouTube Shorts (counts) and long videos (time).
        item("feeds") {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(ListGap)) {
                s.feeds.forEach { feed ->
                    FeedCard(
                        feed = feed,
                        onLower = { applyLimit(feed.platform, feed.limit - 1) },
                        onRaise = { applyLimit(feed.platform, feed.limit + 1) },
                        onEdit = { editing = feed.platform },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }

        item("mood") { MindCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                BrainMascot(mood, size = 88.dp)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    SectionLabel("Brain mood")
                    Text(mood.label, style = MaterialTheme.typography.headlineSmall, color = status.color())
                    Text(mood.message, style = MaterialTheme.typography.bodyMedium, color = MindColors.TextSecondary)
                    Spacer(Modifier.height(8.dp))
                    StreakBadge(s.streak)
                }
            }
        } }

        s.feeds.filter { it.decision.blocked }.forEach { feed ->
            item("locked-${feed.platform.name}") { LockedCard(feed) }
        }

        item("lock") { MindCard {
            ToggleRow(
                icon = Icons.Rounded.Lock,
                title = "Lock Reels & Shorts",
                subtitle = if (s.manualLock) "Locked until you switch it off" else "Instantly block both feeds",
                checked = s.manualLock,
                onCheckedChange = { on ->
                    if (on) vm.setManualLock(true) else gate.request("Unlock Reels & Shorts") { vm.setManualLock(false) }
                },
            )
        } }

        item("long") { LongVideoCard(long) }

        item("calm") { CalmEntryCard(onOpenCalm) }

        item("footer") {
            Text(
                "Private by design · works 100% offline",
                style = MaterialTheme.typography.bodySmall,
                color = MindColors.TextMuted,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
        }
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

/**
 * One feed's day at a glance: its own ring, count, what's left of its own limit, and a −/+
 * adjuster (tap the limit for presets). Instagram and YouTube never share a number.
 */
@Composable
private fun FeedCard(feed: FeedToday, onLower: () -> Unit, onRaise: () -> Unit, onEdit: () -> Unit, modifier: Modifier = Modifier) {
    val status = MoodCalculator.statusFor(MoodCalculator.moodForFraction(feed.fraction))
    val brand = if (feed.platform == Platform.INSTAGRAM) MindColors.Instagram else MindColors.YouTube
    MindCard(modifier, contentPadding = 14.dp) {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                feed.platform.feedName,
                style = MaterialTheme.typography.labelLarge,
                color = brand,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
            )
            Spacer(Modifier.height(8.dp))
            ProgressRing(fraction = feed.fraction, color = status.color(), size = 112.dp, stroke = 10.dp) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("${feed.count}", style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold, color = MindColors.TextPrimary)
                    Text("of ${feed.limit}", style = MaterialTheme.typography.bodySmall, color = MindColors.TextMuted)
                }
            }
            Spacer(Modifier.height(6.dp))
            Text(
                if (feed.left > 0) "${feed.left} left today" else "Limit reached",
                style = MaterialTheme.typography.bodySmall,
                color = status.color(),
            )
            Spacer(Modifier.height(8.dp))
            QuickLimitControl(feed.platform, feed.limit, onLower, onRaise, onEdit)
        }
    }
}

/** −/+ steps for one feed's limit; tap the value for presets and a custom number. */
@Composable
private fun QuickLimitControl(platform: Platform, limit: Int, onLower: () -> Unit, onRaise: () -> Unit, onEdit: () -> Unit) {
    Row(
        Modifier.glass(RoundedCornerShape(50), elevation = 0.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onLower, enabled = limit > AppSettings.MIN_LIMIT, modifier = Modifier.size(32.dp)) {
            Icon(Icons.Rounded.Remove, "Lower ${platform.feedName} limit", Modifier.size(16.dp))
        }
        Row(
            Modifier.clip(RoundedCornerShape(50)).clickable(onClickLabel = "Edit ${platform.feedName} limit", onClick = onEdit).padding(horizontal = 6.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Rounded.Tune, null, Modifier.size(14.dp), tint = MindColors.Accent)
            Spacer(Modifier.width(4.dp))
            Text("$limit/day", style = MaterialTheme.typography.labelMedium, color = MindColors.TextPrimary)
        }
        IconButton(onClick = onRaise, enabled = limit < AppSettings.MAX_LIMIT, modifier = Modifier.size(32.dp)) {
            Icon(Icons.Rounded.Add, "Raise ${platform.feedName} limit", Modifier.size(16.dp))
        }
    }
}

@Composable
private fun LockedCard(feed: FeedToday) {
    val d = feed.decision
    MindCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.Lock, null, tint = MindColors.Accent)
            Spacer(Modifier.width(12.dp))
            Column {
                Text("${feed.platform.feedName} locked · ${d.reason?.title}", style = MaterialTheme.typography.titleMedium, color = MindColors.Accent)
                val until = d.until?.format(TIME_FORMAT)
                Text(
                    listOfNotNull(d.detail, until?.let { "until $it" }).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MindColors.TextSecondary,
                )
            }
        }
    }
}

@Composable
private fun LimitEditorDialog(
    platform: Platform,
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
            Text("${platform.feedName} limit")
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                DailyLimitPicker(current = limit, parse = AppSettings::parseDailyLimit, onApply = onApply)
                ToggleRow(Icons.Rounded.Speed, "At My Limit", "Auto-lock each feed at its own limit", atLimitEnabled, onAtLimit)
                Text("Only ${platform.feedName} is counted against this limit. Raising it or turning auto-lock off follows your Strict Lock and PIN.", style = MaterialTheme.typography.bodySmall, color = MindColors.TextSecondary)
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
                Text("Tones and real nature recordings, fully offline", style = MaterialTheme.typography.bodySmall, color = MindColors.TextSecondary)
            }
            Icon(Icons.Rounded.ChevronRight, null, tint = MindColors.TextSecondary)
        }
    }
}
