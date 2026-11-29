@file:OptIn(ExperimentalLayoutApi::class)

package com.mindpill.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mindpill.app.audio.CalmAudio
import com.mindpill.app.clock.TimerEngine
import com.mindpill.app.domain.audio.Soundscape
import com.mindpill.app.domain.clock.StudyPresets
import com.mindpill.app.domain.clock.StudyStats
import com.mindpill.app.domain.clock.TimerBoard
import com.mindpill.app.ui.StudyViewModel
import com.mindpill.app.ui.components.LocalPageVisible
import com.mindpill.app.ui.components.MindCard
import com.mindpill.app.ui.components.MindScreen
import com.mindpill.app.ui.components.ProgressRing
import com.mindpill.app.ui.components.SectionLabel
import com.mindpill.app.ui.components.Stepper
import com.mindpill.app.ui.components.glass
import com.mindpill.app.ui.components.rememberStrictGate
import com.mindpill.app.ui.containerViewModel
import com.mindpill.app.ui.theme.MindColors
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val UNTIL = DateTimeFormatter.ofPattern("h:mm a")

/** Sounds offered as one-tap focus backgrounds (they play through Focus & Calm). */
private val FOCUS_SOUNDS = listOf(Soundscape.DEEP_FOCUS, Soundscape.BROWN_NOISE, Soundscape.HEAVY_RAIN, Soundscape.MORNING_BIRDS)

/**
 * Study Mode: every focus tool in one place. A session is a countdown that locks Instagram Reels
 * and YouTube Shorts and pauses counting until it ends, so nothing studied around (a lesson video,
 * a stray Short) can be miscounted; long videos stay open for lessons. Sessions survive restarts,
 * show in the Dynamic Island, and can only be ended early here (through Strict Lock when it's on).
 * Recurring focus windows (schedules) live here too.
 */
@Composable
fun StudyModeScreen(onSettings: () -> Unit) {
    val vm = containerViewModel { StudyViewModel(it) }
    val s by vm.state.collectAsStateWithLifecycle()
    val calm by CalmAudio.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val gate = rememberStrictGate(s.strictLock)
    var addingSchedule by remember { mutableStateOf(false) }
    var minutes by rememberSaveable { mutableIntStateOf(StudyPresets.all.first().minutes) }
    var label by rememberSaveable { mutableStateOf(StudyPresets.all.first().label) }
    var emoji by rememberSaveable { mutableStateOf(StudyPresets.all.first().emoji) }
    val today = s.today.toEpochDay()

    if (addingSchedule) {
        AddScheduleDialog(
            onDismiss = { addingSchedule = false },
            onAdd = { name, window, days ->
                addingSchedule = false
                vm.addSchedule(name, window, days)
            },
        )
    }

    MindScreen("Study Mode", "Focus sessions lock Reels & Shorts", onSettings = onSettings) {
        item("session") {
            val session = s.session
            if (session != null) {
                ActiveSession(
                    label = session.label,
                    emoji = session.emoji,
                    endsAt = session.endsAt,
                    durationMs = session.durationMs,
                    onEnd = { gate.request("End your study session early") { TimerEngine.remove(context, session.id) } },
                )
            } else {
                MindCard {
                    SectionLabel("Start a session")
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        StudyPresets.all.forEach { p ->
                            FilterChip(
                                selected = minutes == p.minutes && label == p.label,
                                onClick = {
                                    minutes = p.minutes
                                    label = p.label
                                    emoji = p.emoji
                                },
                                label = { Text("${p.emoji} ${p.label} · ${p.minutes}m") },
                            )
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Stepper("Length", minutes, StudyPresets.MIN_MINUTES..StudyPresets.MAX_MINUTES, { v ->
                        minutes = v
                        label = "Study"
                        emoji = "📚"
                    }, suffix = "m")
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "Reels & Shorts lock and nothing is counted until the session ends. Long YouTube videos stay open for lessons.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MindColors.TextSecondary,
                    )
                    Spacer(Modifier.height(12.dp))
                    Button(onClick = { TimerEngine.startStudy(context, label, emoji, minutes) }, modifier = Modifier.fillMaxWidth().height(48.dp)) {
                        Icon(Icons.AutoMirrored.Rounded.MenuBook, null)
                        Spacer(Modifier.width(8.dp))
                        Text("Start ${minutes}-minute session")
                    }
                }
            }
        }

        item("sound") {
            MindCard {
                SectionLabel("Focus sound")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    FOCUS_SOUNDS.forEach { sound ->
                        val on = calm.playing && (calm.tone == sound || calm.nature == sound)
                        FilterChip(selected = on, onClick = { CalmAudio.toggle(context, sound) }, label = { Text("${sound.emoji} ${sound.label}") })
                    }
                }
                Text(
                    "Plays through Focus & Calm; mix more sounds in the Calm tab.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MindColors.TextMuted,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }
        }

        item("stats") {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                StudyStat("Today", "${StudyStats.minutesOn(s.log, today)}m", "${StudyStats.sessionsOn(s.log, today)} sessions", Modifier.weight(1f))
                StudyStat("7 days", "${StudyStats.minutesInLast(s.log, today, 7)}m", "studied", Modifier.weight(1f))
                StudyStat("Streak", "${StudyStats.streak(s.log, today)}", "days", Modifier.weight(1f))
            }
        }

        item("schedules") {
            MindCard {
                SectionLabel("Focus schedules")
                if (s.schedules.isEmpty()) {
                    Text("Recurring study or work windows when Reels & Shorts stay locked.", style = MaterialTheme.typography.bodyMedium, color = MindColors.TextSecondary)
                }
                s.schedules.forEach { sch ->
                    ScheduleRow(
                        sch,
                        onToggle = { on -> if (on) vm.setScheduleEnabled(sch, true) else gate.request("Pause \"${sch.name}\"") { vm.setScheduleEnabled(sch, false) } },
                        onDelete = { gate.request("Delete \"${sch.name}\"") { vm.deleteSchedule(sch) } },
                    )
                    HorizontalDivider(color = MindColors.Outline.copy(alpha = 0.5f))
                }
                Spacer(Modifier.height(8.dp))
                FilledTonalButton(onClick = { addingSchedule = true }, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Rounded.Add, null)
                    Spacer(Modifier.width(6.dp))
                    Text("Add Schedule")
                }
            }
        }
    }
}

@Composable
private fun ActiveSession(label: String, emoji: String, endsAt: Long, durationMs: Long, onEnd: () -> Unit) {
    // Ticks once a second, and only while this tab is on screen.
    val visible = LocalPageVisible.current
    val now by produceState(System.currentTimeMillis(), endsAt, visible) {
        value = System.currentTimeMillis()
        while (visible && value < endsAt) {
            delay(1_000L - System.currentTimeMillis() % 1_000L)
            value = System.currentTimeMillis()
        }
    }
    val remaining = (endsAt - now).coerceAtLeast(0)
    val fraction = if (durationMs <= 0) 1f else 1f - remaining.toFloat() / durationMs
    MindCard {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            SectionLabel("$emoji $label")
            ProgressRing(fraction = fraction, color = MindColors.Amber, size = 188.dp, stroke = 14.dp) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(TimerBoard.format(remaining), style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold, color = MindColors.TextPrimary)
                    Text("left", style = MaterialTheme.typography.bodySmall, color = MindColors.TextMuted)
                }
            }
            Spacer(Modifier.height(12.dp))
            Row(
                Modifier.glass(RoundedCornerShape(50)).padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Rounded.Lock, null, Modifier.size(16.dp), tint = MindColors.Accent)
                Spacer(Modifier.width(6.dp))
                Text(
                    "Reels & Shorts locked until ${Instant.ofEpochMilli(endsAt).atZone(ZoneId.systemDefault()).format(UNTIL)} · not counted",
                    style = MaterialTheme.typography.labelMedium,
                    color = MindColors.TextPrimary,
                )
            }
            Spacer(Modifier.height(12.dp))
            OutlinedButton(onClick = onEnd, modifier = Modifier.fillMaxWidth()) { Text("End session early") }
        }
    }
}

@Composable
private fun StudyStat(title: String, value: String, caption: String, modifier: Modifier = Modifier) {
    MindCard(modifier, contentPadding = 14.dp) {
        Text(title, style = MaterialTheme.typography.labelMedium, color = MindColors.TextSecondary)
        Text(value, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = MindColors.Accent)
        Text(caption, style = MaterialTheme.typography.bodySmall, color = MindColors.TextMuted)
    }
}
