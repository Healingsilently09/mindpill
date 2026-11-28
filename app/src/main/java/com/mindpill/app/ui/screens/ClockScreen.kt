@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package com.mindpill.app.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import android.content.Context
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.mindpill.app.AppContainer
import com.mindpill.app.clock.TimerEngine
import com.mindpill.app.data.Alarm
import com.mindpill.app.data.AlarmDefaults
import com.mindpill.app.data.ClockPrefs
import com.mindpill.app.data.CustomTimer
import com.mindpill.app.domain.clock.AlarmMath
import com.mindpill.app.domain.clock.HabitTimer
import com.mindpill.app.domain.clock.TimerBoard
import com.mindpill.app.domain.clock.TimerPresets
import com.mindpill.app.domain.clock.TimerStatus
import com.mindpill.app.domain.clock.WorldClock
import com.mindpill.app.ui.components.*
import com.mindpill.app.ui.containerViewModel
import com.mindpill.app.ui.theme.MindColors
import com.mindpill.app.ui.theme.MindMotion
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

class ClockViewModel(private val c: AppContainer) : ViewModel() {
    val alarms: StateFlow<List<Alarm>> = c.alarms.alarms.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val prefs: StateFlow<ClockPrefs> = c.clockSettings.prefs.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ClockPrefs())

    /** Saves and (re)schedules; editing clears any pending snooze or skip. */
    fun saveAlarm(alarm: Alarm) = viewModelScope.launch {
        val clean = alarm.copy(snoozeCount = 0, snoozedUntil = null, skipUntil = null)
        val id = c.alarms.save(clean)
        c.alarmScheduler.schedule(clean.copy(id = id))
    }

    fun setEnabled(alarm: Alarm, on: Boolean) = saveAlarm(alarm.copy(enabled = on))

    fun deleteAlarm(alarm: Alarm) = viewModelScope.launch {
        c.alarmScheduler.cancel(alarm.id)
        c.alarms.delete(alarm)
    }

    fun setDefaults(d: AlarmDefaults) = viewModelScope.launch { c.clockSettings.setDefaults(d) }
    fun addZone(zone: String) = viewModelScope.launch { c.clockSettings.setWorldZones(prefs.value.worldZones + zone) }
    fun removeZone(zone: String) = viewModelScope.launch { c.clockSettings.setWorldZones(prefs.value.worldZones - zone) }
    fun addCustomTimer(t: CustomTimer) = viewModelScope.launch { c.clockSettings.addCustomTimer(t) }
    fun removeCustomTimer(t: CustomTimer) = viewModelScope.launch { c.clockSettings.removeCustomTimer(t) }
}

private enum class ClockSection(val label: String) { ALARMS("Alarms"), TIMERS("Timers"), WORLD("World") }

private val TIME = DateTimeFormatter.ofPattern("h:mm")
private val AMPM = DateTimeFormatter.ofPattern("a")

@Composable
fun ClockScreen(onSettings: () -> Unit, onAlarmSettings: () -> Unit) {
    val vm = containerViewModel { ClockViewModel(it) }
    val context = LocalContext.current
    var section by rememberSaveable { mutableStateOf(ClockSection.ALARMS) }
    val alarms by vm.alarms.collectAsStateWithLifecycle()
    val prefs by vm.prefs.collectAsStateWithLifecycle()
    val timers by TimerEngine.timers.collectAsStateWithLifecycle()
    val now by rememberMinuteClock()
    var editing by remember { mutableStateOf<Alarm?>(null) }
    var creatingTimer by remember { mutableStateOf(false) }
    var addingCity by remember { mutableStateOf(false) }
    // Ticks once a second only while the Timers list is showing and a timer runs.
    val ticking = section == ClockSection.TIMERS && TimerBoard.anyRunning(timers) && LocalPageVisible.current
    val timerNow by produceState(System.currentTimeMillis(), ticking) {
        value = System.currentTimeMillis()
        while (ticking) {
            delay(1_000L - System.currentTimeMillis() % 1_000L)
            value = System.currentTimeMillis()
        }
    }

    MindScreen("Clock", "Alarms, habit timers and world time, offline", onSettings = onSettings) {
        item("sections") {
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                ClockSection.entries.forEachIndexed { i, s ->
                    SegmentedButton(
                        selected = section == s,
                        onClick = { section = s },
                        shape = SegmentedButtonDefaults.itemShape(i, ClockSection.entries.size),
                        colors = SegmentedButtonDefaults.colors(
                            activeContainerColor = MindColors.Amber, activeContentColor = MindColors.OnAmber,
                            inactiveContainerColor = Color.Transparent, inactiveContentColor = MindColors.TextPrimary,
                        ),
                    ) { Text(s.label) }
                }
            }
        }
        when (section) {
            ClockSection.ALARMS -> alarmItems(alarms, now, vm, onAlarmSettings, onNew = {
                editing = Alarm.fromDefaults(prefs.defaults, now.plusHours(1).hour, 0)
            }, onEdit = { editing = it })
            ClockSection.TIMERS -> timerItems(context, timers, timerNow, prefs, vm, onCustom = { creatingTimer = true })
            ClockSection.WORLD -> worldItems(prefs, now, vm, onAdd = { addingCity = true })
        }
    }

    editing?.let { a ->
        AlarmEditorDialog(
            initial = a,
            onSave = { vm.saveAlarm(it); editing = null },
            onDelete = if (a.id != 0L) ({ vm.deleteAlarm(a); editing = null }) else null,
            onDismiss = { editing = null },
        )
    }
    if (creatingTimer) {
        CustomTimerDialog(
            onStart = { label, minutes, save ->
                creatingTimer = false
                TimerEngine.start(context, label, "⏱️", minutes * 60_000L)
                if (save) vm.addCustomTimer(CustomTimer(label, minutes))
            },
            onDismiss = { creatingTimer = false },
        )
    }
    if (addingCity) {
        CitySearchDialog(
            pinned = prefs.worldZones.toSet(),
            onPick = { vm.addZone(it); addingCity = false },
            onDismiss = { addingCity = false },
        )
    }
}

/** Current time, refreshed on minute boundaries while visible. */
@Composable
private fun rememberMinuteClock(): State<ZonedDateTime> = produceState(ZonedDateTime.now()) {
    while (true) {
        value = ZonedDateTime.now()
        delay(60_000L - System.currentTimeMillis() % 60_000L)
    }
}

// ---- Alarms ------------------------------------------------------------------------------

private fun LazyListScope.alarmItems(
    alarms: List<Alarm>,
    now: ZonedDateTime,
    vm: ClockViewModel,
    onAlarmSettings: () -> Unit,
    onNew: () -> Unit,
    onEdit: (Alarm) -> Unit,
) {
    item("alarm-permissions") { ClockPermissionCard() }
    item("alarm-actions") {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            FilledTonalButton(onClick = onNew, modifier = Modifier.weight(1f)) {
                Icon(Icons.Rounded.Add, null)
                Spacer(Modifier.width(6.dp))
                Text("New alarm")
            }
            OutlinedButton(onClick = onAlarmSettings, modifier = Modifier.weight(1f)) {
                Icon(Icons.Rounded.Tune, null, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Alarm settings")
            }
        }
    }
    if (alarms.isEmpty()) {
        item("alarm-empty") {
            MindCard {
                Text("No alarms yet", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Add a Smart Alarm with gentle volume, a dismiss challenge and optional flip or shake gestures.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MindColors.TextSecondary,
                )
            }
        }
    }
    items(alarms, key = { "alarm-${it.id}" }) { alarm -> AlarmCard(alarm, now, onClick = { onEdit(alarm) }, onToggle = { vm.setEnabled(alarm, it) }) }
}

@Composable
private fun AlarmCard(alarm: Alarm, now: ZonedDateTime, onClick: () -> Unit, onToggle: (Boolean) -> Unit) {
    val next = AlarmMath.nextRing(alarm.rule, now)
    MindCard(Modifier.clip(CardShape).clickable(onClick = onClick)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.Bottom) {
                    val t = LocalTime.of(alarm.hour, alarm.minute)
                    Text(
                        t.format(TIME),
                        style = MaterialTheme.typography.displaySmall,
                        fontWeight = FontWeight.Bold,
                        color = if (alarm.enabled) MindColors.TextPrimary else MindColors.TextMuted,
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(t.format(AMPM), style = MaterialTheme.typography.titleMedium, color = MindColors.TextSecondary, modifier = Modifier.padding(bottom = 6.dp))
                }
                Text("${alarm.displayLabel} · ${AlarmMath.describeRepeat(alarm.days)}", style = MaterialTheme.typography.bodyMedium, color = MindColors.TextSecondary)
                Text(
                    when {
                        next == null -> "Off"
                        alarm.snoozedUntil != null && alarm.snoozedUntil > System.currentTimeMillis() -> "Snoozed · ${AlarmMath.untilLabel(now, next)}"
                        else -> AlarmMath.untilLabel(now, next)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (next != null) MindColors.Accent else MindColors.TextMuted,
                )
            }
            Switch(checked = alarm.enabled, onCheckedChange = onToggle, colors = mindSwitchColors())
        }
    }
}

// ---- Timers ------------------------------------------------------------------------------

private fun LazyListScope.timerItems(
    context: Context,
    timers: List<HabitTimer>,
    now: Long,
    prefs: ClockPrefs,
    vm: ClockViewModel,
    onCustom: () -> Unit,
) {
    items(timers, key = { "timer-${it.id}" }) { t -> TimerCard(t, now) }
    item("timer-presets") {
        MindCard {
            SectionLabel("One-tap habits")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                TimerPresets.all.forEach { p ->
                    PresetChip(p.emoji, p.label, "${p.minutes}m") { TimerEngine.start(context, p.label, p.emoji, p.durationMs) }
                }
                prefs.customTimers.forEach { ct ->
                    PresetChip("⏱️", ct.label, "${ct.minutes}m", onRemove = { vm.removeCustomTimer(ct) }) {
                        TimerEngine.start(context, ct.label, "⏱️", ct.minutes * 60_000L)
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            OutlinedButton(onClick = onCustom, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Rounded.Add, null)
                Spacer(Modifier.width(6.dp))
                Text("Custom timer")
            }
        }
    }
}

@Composable
private fun PresetChip(emoji: String, label: String, duration: String, onRemove: (() -> Unit)? = null, onClick: () -> Unit) {
    Row(
        Modifier
            .glass(RoundedCornerShape(16.dp), elevation = 2.dp)
            .clickable(onClick = onClick)
            .padding(start = 12.dp, end = if (onRemove != null) 4.dp else 14.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(emoji, style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.width(8.dp))
        Column {
            Text(label, style = MaterialTheme.typography.labelLarge, color = MindColors.TextPrimary)
            Text(duration, style = MaterialTheme.typography.bodySmall, color = MindColors.TextSecondary)
        }
        if (onRemove != null) {
            IconButton(onClick = onRemove, modifier = Modifier.size(32.dp)) {
                Icon(Icons.Rounded.Close, "Remove $label", Modifier.size(16.dp), tint = MindColors.TextMuted)
            }
        }
    }
}

@Composable
private fun TimerCard(t: HabitTimer, now: Long) {
    val context = LocalContext.current
    val progress = t.progress(now)
    val track = MindColors.Track
    val arc = if (t.status == TimerStatus.FINISHED) MindColors.Good else MindColors.Amber
    MindCard(contentPadding = 16.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(64.dp), contentAlignment = Alignment.Center) {
                Spacer(
                    Modifier.size(64.dp).drawWithCache {
                        val stroke = 6.dp.toPx()
                        val topLeft = Offset(stroke / 2, stroke / 2)
                        val arcSize = Size(size.width - stroke, size.height - stroke)
                        val trackStyle = Stroke(stroke)
                        val arcStyle = Stroke(stroke, cap = StrokeCap.Round)
                        onDrawBehind {
                            drawArc(track, -90f, 360f, false, topLeft, arcSize, style = trackStyle)
                            drawArc(arc, -90f, 360f * progress, false, topLeft, arcSize, style = arcStyle)
                        }
                    },
                )
                Text(t.emoji, style = MaterialTheme.typography.titleLarge)
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(t.label, style = MaterialTheme.typography.titleMedium)
                Text(
                    if (t.status == TimerStatus.FINISHED) "Done ✓" else TimerBoard.format(t.remaining(now)),
                    style = MaterialTheme.typography.headlineSmall,
                    color = if (t.status == TimerStatus.FINISHED) MindColors.Good else MindColors.TextPrimary,
                )
                if (t.status == TimerStatus.PAUSED) Text("Paused", style = MaterialTheme.typography.bodySmall, color = MindColors.TextMuted)
            }
            when (t.status) {
                TimerStatus.RUNNING -> IconButton(onClick = { TimerEngine.pause(context, t.id) }) { Icon(Icons.Rounded.Pause, "Pause ${t.label}") }
                TimerStatus.PAUSED -> IconButton(onClick = { TimerEngine.resume(context, t.id) }) { Icon(Icons.Rounded.PlayArrow, "Resume ${t.label}") }
                TimerStatus.FINISHED -> IconButton(onClick = { TimerEngine.resume(context, t.id) }) { Icon(Icons.Rounded.Replay, "Restart ${t.label}") }
            }
            IconButton(onClick = { TimerEngine.reset(context, t.id) }) { Icon(Icons.Rounded.RestartAlt, "Reset ${t.label}") }
            IconButton(onClick = { TimerEngine.remove(context, t.id) }) { Icon(Icons.Rounded.Close, "Remove ${t.label}", tint = MindColors.TextMuted) }
        }
    }
}

@Composable
private fun CustomTimerDialog(onStart: (String, Int, Boolean) -> Unit, onDismiss: () -> Unit) {
    var label by remember { mutableStateOf("Focus") }
    var minutes by remember { mutableIntStateOf(10) }
    var save by remember { mutableStateOf(true) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MindColors.GlassStrong,
        title = {
            DialogBackdropBlur()
            Text("Custom timer")
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(value = label, onValueChange = { label = it.take(24) }, label = { Text("Name") }, singleLine = true)
                Stepper("Minutes", minutes, 1..TimerPresets.MAX_CUSTOM_MINUTES, { minutes = it }, suffix = "m")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(5, 10, 20, 40, 60, 90).forEach { m -> FilterChip(selected = minutes == m, onClick = { minutes = m }, label = { Text("${m}m") }) }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = save, onCheckedChange = { save = it })
                    Text("Save as a one-tap habit")
                }
            }
        },
        confirmButton = { Button(onClick = { onStart(label.trim().ifBlank { "Timer" }, minutes, save) }) { Text("Start") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

// ---- World clock -------------------------------------------------------------------------

private fun LazyListScope.worldItems(prefs: ClockPrefs, now: ZonedDateTime, vm: ClockViewModel, onAdd: () -> Unit) {
    val home = now.zone
    item("world-local") {
        MindCard {
            SectionLabel("Local time")
            Row(verticalAlignment = Alignment.Bottom) {
                Text(now.format(TIME), style = MaterialTheme.typography.displayMedium, fontWeight = FontWeight.Bold)
                Spacer(Modifier.width(8.dp))
                Text(now.format(AMPM), style = MaterialTheme.typography.titleLarge, color = MindColors.TextSecondary, modifier = Modifier.padding(bottom = 8.dp))
            }
            Text(WorldClock.cityForZone(home.id).name, style = MaterialTheme.typography.bodyMedium, color = MindColors.TextSecondary)
        }
    }
    items(prefs.worldZones.filter(WorldClock::isValidZone), key = { "zone-$it" }) { id ->
        val zone = ZoneId.of(id)
        val city = WorldClock.cityForZone(id)
        val instant: Instant = now.toInstant()
        val local = instant.atZone(zone)
        MindCard(contentPadding = 16.dp) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(city.name, style = MaterialTheme.typography.titleMedium)
                    Text(
                        "${WorldClock.dayLabel(zone, home, instant)} · ${WorldClock.offsetLabel(zone, home, instant)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MindColors.TextSecondary,
                    )
                }
                Text(local.format(TIME), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                Spacer(Modifier.width(4.dp))
                Text(local.format(AMPM), style = MaterialTheme.typography.bodyMedium, color = MindColors.TextSecondary)
                IconButton(onClick = { vm.removeZone(id) }) { Icon(Icons.Rounded.Close, "Remove ${city.name}", tint = MindColors.TextMuted) }
            }
        }
    }
    item("world-add") {
        FilledTonalButton(onClick = onAdd, modifier = Modifier.fillMaxWidth()) {
            Icon(Icons.Rounded.Public, null)
            Spacer(Modifier.width(6.dp))
            Text("Add city")
        }
    }
}

@Composable
private fun CitySearchDialog(pinned: Set<String>, onPick: (String) -> Unit, onDismiss: () -> Unit) {
    var query by remember { mutableStateOf("") }
    val results = remember(query) { WorldClock.search(query) }
    val shape = RoundedCornerShape(28.dp)
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        GlassDialogContent {
            Surface(shape = shape, color = Color.Transparent, modifier = Modifier.fillMaxWidth(0.92f).height(560.dp).glass(shape, strong = true, elevation = 24.dp)) {
                Column(Modifier.padding(20.dp)) {
                    Text("Add a city", style = MaterialTheme.typography.titleLarge)
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        placeholder = { Text("Search cities or time zones") },
                        leadingIcon = { Icon(Icons.Rounded.Search, null) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(8.dp))
                    LazyColumn(Modifier.weight(1f)) {
                        items(results, key = { it.name + it.zoneId }) { city ->
                            val already = city.zoneId in pinned
                            Row(
                                Modifier.fillMaxWidth().clickable(enabled = !already) { onPick(city.zoneId) }.padding(vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(city.name, style = MaterialTheme.typography.bodyLarge, color = if (already) MindColors.TextMuted else MindColors.TextPrimary)
                                    Text(city.country, style = MaterialTheme.typography.bodySmall, color = MindColors.TextSecondary)
                                }
                                if (already) Icon(Icons.Rounded.Check, "Already added", tint = MindColors.Good)
                            }
                        }
                    }
                    TextButton(onClick = onDismiss, modifier = Modifier.align(Alignment.End)) { Text("Close") }
                }
            }
        }
    }
}
