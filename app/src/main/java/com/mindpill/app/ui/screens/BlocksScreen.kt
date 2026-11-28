@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package com.mindpill.app.ui.screens

import androidx.compose.foundation.layout.*
import com.mindpill.app.data.settings.AppSettings
import com.mindpill.app.domain.BlockDecision
import com.mindpill.app.domain.Platform
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mindpill.app.domain.Schedule
import com.mindpill.app.domain.TimeWindow
import com.mindpill.app.ui.BlocksViewModel
import com.mindpill.app.ui.components.*
import com.mindpill.app.ui.containerViewModel
import com.mindpill.app.ui.theme.MindColors
import java.time.DayOfWeek
import java.time.format.DateTimeFormatter

private val UNTIL_FORMAT = DateTimeFormatter.ofPattern("h:mm a")
private val DAY_LETTERS = listOf("M", "T", "W", "T", "F", "S", "S")

@Composable
fun BlocksScreen(onSettings: () -> Unit) {
    val vm = containerViewModel { BlocksViewModel(it) }
    val st by vm.state.collectAsStateWithLifecycle()
    val s = st.settings
    val gate = rememberStrictGate(s.strictLock)
    var editingNight by remember { mutableStateOf<Boolean?>(null) } // true=start, false=end
    var addingSchedule by remember { mutableStateOf(false) }

    MindScreen("Blocks", "Decide when Reels & Shorts are off-limits", onSettings = onSettings) {
        item("b1") {
            MindCard {
                SectionLabel("Your day")
                DayTimelineBar(st.segments, st.nowMinute)
                Spacer(Modifier.height(12.dp))
                // Each feed has its own state: hitting the Instagram limit leaves Shorts open, and vice versa.
                Platform.entries.forEach { p ->
                    val d = st.decisions[p] ?: BlockDecision.Open
                    Row(Modifier.padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(if (d.blocked) Icons.Rounded.Lock else Icons.Rounded.LockOpen, null, Modifier.size(18.dp), tint = if (d.blocked) MindColors.Accent else MindColors.Good)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            if (d.blocked) "${p.feedName} locked · ${d.reason?.title}${d.until?.let { " until ${it.format(UNTIL_FORMAT)}" }.orEmpty()}"
                            else "${p.feedName} open · ${st.counts[p]} of ${st.settings.limitFor(p)} today",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MindColors.TextPrimary,
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    Legend(MindColors.Night, "Night Lock")
                    Legend(MindColors.Amber, "Schedules")
                    Legend(MindColors.Good.copy(alpha = 0.5f), "Open")
                }
            }
        }
        item("b2") {
            MindCard {
                ToggleRow(
                    Icons.Rounded.Bedtime, "Night Lock",
                    "Curfew ${TimeWindow.formatMinute(s.nightStartMinute)} – ${TimeWindow.formatMinute(s.nightEndMinute)}",
                    s.nightLockEnabled,
                    { on -> if (on) vm.setNightLock(true) else gate.request("Turn off Night Lock") { vm.setNightLock(false) } },
                    tint = MindColors.Night,
                )
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedButton(onClick = { editingNight = true }, modifier = Modifier.weight(1f)) {
                        Text("From ${TimeWindow.formatMinute(s.nightStartMinute)}")
                    }
                    OutlinedButton(onClick = { editingNight = false }, modifier = Modifier.weight(1f)) {
                        Text("To ${TimeWindow.formatMinute(s.nightEndMinute)}")
                    }
                }
            }
        }
        item("b3") {
            MindCard {
                ToggleRow(
                    Icons.Rounded.Speed, "At My Limit",
                    "Each feed locks on its own when it reaches its own limit",
                    s.atLimitEnabled,
                    { on -> if (on) vm.setAtLimit(true) else gate.request("Turn off At My Limit") { vm.setAtLimit(false) } },
                )
                Spacer(Modifier.height(8.dp))
                Platform.entries.forEach { p ->
                    val current = s.limitFor(p)
                    Stepper(
                        if (p == Platform.INSTAGRAM) "Reels" else "Shorts", current, AppSettings.MIN_LIMIT..AppSettings.MAX_LIMIT,
                        { v ->
                            if (v > current) gate.request("Raise your ${p.feedName} limit to $v") { vm.setLimit(p, v) }
                            else vm.setLimit(p, v)
                        },
                        suffix = "",
                    )
                }
            }
        }
        item("b4") {
            MindCard {
                ToggleRow(
                    Icons.Rounded.HourglassBottom, "Cooldown",
                    "${s.cooldownReels} reels every ${s.cooldownHours} ${if (s.cooldownHours == 1) "hour" else "hours"}",
                    s.cooldownEnabled,
                    { on -> if (on) vm.setCooldown(true) else gate.request("Turn off Cooldown") { vm.setCooldown(false) } },
                )
                Spacer(Modifier.height(8.dp))
                Stepper("Reels", s.cooldownReels, 1..100, { v ->
                    if (v > s.cooldownReels) gate.request("Allow more reels per cooldown") { vm.setCooldownRule(v, s.cooldownHours) }
                    else vm.setCooldownRule(v, s.cooldownHours)
                })
                Stepper("Hours", s.cooldownHours, 1..12, { v ->
                    if (v < s.cooldownHours) gate.request("Shorten the cooldown window") { vm.setCooldownRule(s.cooldownReels, v) }
                    else vm.setCooldownRule(s.cooldownReels, v)
                }, suffix = "h")
            }
        }
        item("b5") {
            MindCard {
                SectionLabel("Focus schedules")
                if (st.schedules.isEmpty()) {
                    Text("Add study or work windows when Reels & Shorts stay locked.", style = MaterialTheme.typography.bodyMedium, color = MindColors.TextSecondary)
                }
                st.schedules.forEach { sch ->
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
        item("b6") {
            MindCard {
                ToggleRow(
                    Icons.Rounded.Shield, "Strict Lock",
                    "Turning any lock off needs a 30-second breathing countdown",
                    s.strictLock,
                    { on -> if (on) vm.setStrictLock(true) else gate.request("Turn off Strict Lock") { vm.setStrictLock(false) } },
                )
            }
        }
    }

    editingNight?.let { isStart ->
        val current = if (isStart) s.nightStartMinute else s.nightEndMinute
        TimePickerDialog(
            title = if (isStart) "Night Lock starts" else "Night Lock ends",
            initialMinute = current,
            onDismiss = { editingNight = null },
            onConfirm = { minute ->
                editingNight = null
                val newStart = if (isStart) minute else s.nightStartMinute
                val newEnd = if (isStart) s.nightEndMinute else minute
                val shrinks = TimeWindow(newStart, newEnd).durationMinutes < s.nightWindow.durationMinutes
                if (s.nightLockEnabled && shrinks) gate.request("Shorten Night Lock") { vm.setNightWindow(newStart, newEnd) }
                else vm.setNightWindow(newStart, newEnd)
            },
        )
    }

    if (addingSchedule) {
        AddScheduleDialog(
            onDismiss = { addingSchedule = false },
            onAdd = { name, window, days ->
                addingSchedule = false
                vm.addSchedule(name, window, days)
            },
        )
    }
}

@Composable
private fun Legend(color: androidx.compose.ui.graphics.Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Surface(Modifier.size(10.dp), shape = androidx.compose.foundation.shape.CircleShape, color = color) {}
        Spacer(Modifier.width(6.dp))
        Text(label, style = MaterialTheme.typography.bodySmall, color = MindColors.TextSecondary)
    }
}

@Composable
private fun ScheduleRow(s: Schedule, onToggle: (Boolean) -> Unit, onDelete: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(s.name, style = MaterialTheme.typography.titleMedium)
            Text(
                "${TimeWindow.formatMinute(s.window.startMinute)} – ${TimeWindow.formatMinute(s.window.endMinute)} · ${daysLabel(s.days)}",
                style = MaterialTheme.typography.bodySmall,
                color = MindColors.TextSecondary,
            )
        }
        IconButton(onClick = onDelete) { Icon(Icons.Rounded.DeleteOutline, "Delete ${s.name}", tint = MindColors.TextSecondary) }
        Switch(checked = s.enabled, onCheckedChange = onToggle, colors = mindSwitchColors())
    }
}

private fun daysLabel(days: Set<DayOfWeek>): String = when {
    days.size == 7 || days.isEmpty() -> "Every day"
    days == setOf(DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY, DayOfWeek.FRIDAY) -> "Weekdays"
    days == setOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY) -> "Weekends"
    else -> DayOfWeek.entries.filter { it in days }.joinToString(" ") { it.name.take(2).lowercase().replaceFirstChar(Char::titlecase) }
}

@Composable
fun TimePickerDialog(title: String, initialMinute: Int, onDismiss: () -> Unit, onConfirm: (Int) -> Unit) {
    val state = rememberTimePickerState(initialHour = initialMinute / 60, initialMinute = initialMinute % 60, is24Hour = false)
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MindColors.GlassStrong,
        title = {
            DialogBackdropBlur()
            Text(title)
        },
        text = { TimePicker(state = state) },
        confirmButton = { TextButton(onClick = { onConfirm(state.hour * 60 + state.minute) }) { Text("Set") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun AddScheduleDialog(onDismiss: () -> Unit, onAdd: (String, TimeWindow, Set<DayOfWeek>) -> Unit) {
    var name by remember { mutableStateOf("Study time") }
    var start by remember { mutableIntStateOf(9 * 60) }
    var end by remember { mutableIntStateOf(12 * 60) }
    var days by remember { mutableStateOf(setOf(DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY, DayOfWeek.FRIDAY)) }
    var picking by remember { mutableStateOf<Boolean?>(null) }
    val valid = name.isNotBlank() && start != end && days.isNotEmpty()

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MindColors.GlassStrong,
        title = {
            DialogBackdropBlur()
            Text("New focus schedule")
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(value = name, onValueChange = { name = it.take(32) }, label = { Text("Name") }, singleLine = true)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { picking = true }, modifier = Modifier.weight(1f)) { Text(TimeWindow.formatMinute(start)) }
                    OutlinedButton(onClick = { picking = false }, modifier = Modifier.weight(1f)) { Text(TimeWindow.formatMinute(end)) }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    DayOfWeek.entries.forEachIndexed { i, d ->
                        FilterChip(
                            selected = d in days,
                            onClick = { days = if (d in days) days - d else days + d },
                            label = { Text(DAY_LETTERS[i]) },
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = valid, onClick = { onAdd(name.trim(), TimeWindow(start, end), days) }) { Text("Add") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )

    picking?.let { isStart ->
        TimePickerDialog(
            title = if (isStart) "Starts at" else "Ends at",
            initialMinute = if (isStart) start else end,
            onDismiss = { picking = null },
            onConfirm = { m ->
                if (isStart) start = m else end = m
                picking = null
            },
        )
    }
}
