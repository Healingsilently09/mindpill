package com.mindpill.app.ui.screens

import androidx.compose.foundation.layout.*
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
import com.mindpill.app.ui.TodayViewModel
import com.mindpill.app.ui.components.*
import com.mindpill.app.ui.containerViewModel
import com.mindpill.app.ui.theme.MindColors
import com.mindpill.app.ui.theme.color
import com.mindpill.app.util.Permissions
import java.time.format.DateTimeFormatter

private val DATE_FORMAT = DateTimeFormatter.ofPattern("EEEE, MMM d")
private val TIME_FORMAT = DateTimeFormatter.ofPattern("h:mm a")

@Composable
fun TodayScreen(onSettings: () -> Unit, onSetup: () -> Unit) {
    val vm = containerViewModel { TodayViewModel(it) }
    val s by vm.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var trackingOn by remember { mutableStateOf(true) }
    LifecycleResumeEffect(Unit) {
        trackingOn = Permissions.isAccessibilityEnabled(context)
        onPauseOrDispose { }
    }
    val gate = rememberStrictGate(s.strictLock)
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

        Text(
            "Private by design · works 100% offline",
            style = MaterialTheme.typography.bodySmall,
            color = MindColors.TextMuted,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp),
        )
    }
}
