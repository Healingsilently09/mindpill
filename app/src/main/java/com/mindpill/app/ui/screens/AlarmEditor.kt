@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package com.mindpill.app.ui.screens

import android.app.Activity
import android.content.Intent
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mindpill.app.clock.ClockPermissions
import com.mindpill.app.data.Alarm
import com.mindpill.app.data.AlarmDefaults
import com.mindpill.app.domain.clock.AlarmGesture
import com.mindpill.app.domain.clock.AlarmMath
import com.mindpill.app.domain.clock.DismissChallenge
import com.mindpill.app.ui.components.*
import com.mindpill.app.ui.containerViewModel
import com.mindpill.app.ui.theme.MindColors
import com.mindpill.app.util.Permissions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.DayOfWeek

private val DAY_LETTERS = listOf("M", "T", "W", "T", "F", "S", "S")

fun Alarm.options() = AlarmDefaults(vibrate, snoozeMinutes, maxSnoozes, gradualVolume, ringMinutes, challenge, gesture, reminder, ringtoneUri)

fun Alarm.withOptions(o: AlarmDefaults) = copy(
    vibrate = o.vibrate, snoozeMinutes = o.snoozeMinutes, maxSnoozes = o.maxSnoozes, gradualVolume = o.gradualVolume,
    ringMinutes = o.ringMinutes, challenge = o.challenge, gesture = o.gesture, reminder = o.reminder, ringtoneUri = o.ringtoneUri,
)

/** Create or edit one alarm in a frosted dialog. */
@Composable
fun AlarmEditorDialog(initial: Alarm, onSave: (Alarm) -> Unit, onDelete: (() -> Unit)?, onDismiss: () -> Unit) {
    var draft by remember { mutableStateOf(initial) }
    val time = rememberTimePickerState(initialHour = initial.hour, initialMinute = initial.minute, is24Hour = false)
    val shape = RoundedCornerShape(28.dp)
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        GlassDialogContent {
            Surface(
                shape = shape,
                color = Color.Transparent,
                modifier = Modifier.fillMaxWidth(0.94f).heightIn(max = 720.dp).glass(shape, strong = true, elevation = 24.dp),
            ) {
                Column(Modifier.verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Text(if (initial.id == 0L) "New alarm" else "Edit alarm", style = MaterialTheme.typography.titleLarge)
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { TimePicker(state = time) }
                    OutlinedTextField(
                        value = draft.label,
                        onValueChange = { draft = draft.copy(label = it.take(40)) },
                        label = { Text("Label") },
                        placeholder = { Text("Wake up, Gym, Meds…") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    RepeatPicker(draft.days) { draft = draft.copy(days = it) }
                    AlarmOptionsEditor(draft.options()) { draft = draft.withOptions(it) }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (onDelete != null) {
                            TextButton(onClick = onDelete) { Text("Delete", color = MindColors.Over) }
                        }
                        Spacer(Modifier.weight(1f))
                        TextButton(onClick = onDismiss) { Text("Cancel") }
                        Button(onClick = { onSave(draft.copy(hour = time.hour, minute = time.minute, enabled = true)) }) { Text("Save") }
                    }
                }
            }
        }
    }
}

@Composable
private fun RepeatPicker(days: Set<DayOfWeek>, onChange: (Set<DayOfWeek>) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionLabel("Repeat · ${AlarmMath.describeRepeat(days)}", Modifier.padding(bottom = 0.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("Once" to emptySet(), "Every day" to AlarmMath.EVERY_DAY, "Weekdays" to AlarmMath.WEEKDAYS, "Weekends" to AlarmMath.WEEKENDS)
                .forEach { (label, preset) -> FilterChip(selected = days == preset, onClick = { onChange(preset) }, label = { Text(label) }) }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            DayOfWeek.entries.forEachIndexed { i, d ->
                FilterChip(
                    selected = d in days,
                    onClick = { onChange(if (d in days) days - d else days + d) },
                    label = { Text(DAY_LETTERS[i]) },
                )
            }
        }
    }
}

/** Sound, vibration, snooze, ring duration, dismiss challenge, gesture and reminder options. */
@Composable
fun AlarmOptionsEditor(options: AlarmDefaults, onChange: (AlarmDefaults) -> Unit) {
    val context = LocalContext.current
    val soundTitle by produceState("Default alarm", options.ringtoneUri) {
        value = withContext(Dispatchers.IO) {
            val uri = options.ringtoneUri?.let(Uri::parse) ?: return@withContext "Default alarm"
            runCatching { RingtoneManager.getRingtone(context, uri)?.getTitle(context) }.getOrNull() ?: "Custom sound"
        }
    }
    val systemPicker = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val uri: Uri? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                result.data?.getParcelableExtra(RingtoneManager.EXTRA_RINGTONE_PICKED_URI, Uri::class.java)
            } else {
                @Suppress("DEPRECATION")
                result.data?.getParcelableExtra(RingtoneManager.EXTRA_RINGTONE_PICKED_URI)
            }
            onChange(options.copy(ringtoneUri = uri?.toString()))
        }
    }
    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            runCatching { context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            onChange(options.copy(ringtoneUri = uri.toString()))
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SectionLabel("Sound", Modifier.padding(bottom = 0.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.MusicNote, null, tint = MindColors.Accent)
            Spacer(Modifier.width(10.dp))
            Text(soundTitle, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, maxLines = 1)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = {
                systemPicker.launch(
                    Intent(RingtoneManager.ACTION_RINGTONE_PICKER)
                        .putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, RingtoneManager.TYPE_ALARM)
                        .putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_DEFAULT, true)
                        .putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, false)
                        .putExtra(RingtoneManager.EXTRA_RINGTONE_EXISTING_URI, options.ringtoneUri?.let(Uri::parse)),
                )
            }, modifier = Modifier.weight(1f)) { Text("Alarm sounds") }
            OutlinedButton(onClick = { filePicker.launch(arrayOf("audio/*")) }, modifier = Modifier.weight(1f)) { Text("From files") }
        }
        ToggleRow(Icons.Rounded.Vibration, "Vibrate", "Pulse while ringing", options.vibrate, { onChange(options.copy(vibrate = it)) })
        ToggleRow(Icons.AutoMirrored.Rounded.VolumeUp, "Gradual volume", "Fade in over 30 seconds", options.gradualVolume, { onChange(options.copy(gradualVolume = it)) })
        ToggleRow(Icons.Rounded.NotificationsActive, "15-minute reminder", "Heads-up before it rings, with a skip option", options.reminder, { onChange(options.copy(reminder = it)) })

        SectionLabel("Snooze & ringing", Modifier.padding(top = 4.dp, bottom = 0.dp))
        Stepper("Snooze", options.snoozeMinutes, 1..30, { onChange(options.copy(snoozeMinutes = it)) }, suffix = "m")
        Stepper("Max", options.maxSnoozes, 0..10, { onChange(options.copy(maxSnoozes = it)) }, suffix = "×")
        Stepper("Ring", options.ringMinutes, 1..30, { onChange(options.copy(ringMinutes = it)) }, suffix = "m")
        Text(
            if (options.maxSnoozes == 0) "Snooze is off. Auto-silences after ${options.ringMinutes} min."
            else "Up to ${options.maxSnoozes} snoozes of ${options.snoozeMinutes} min. Auto-silences after ${options.ringMinutes} min.",
            style = MaterialTheme.typography.bodySmall,
            color = MindColors.TextSecondary,
        )

        SectionLabel("Dismiss challenge", Modifier.padding(top = 4.dp, bottom = 0.dp))
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            DismissChallenge.entries.forEachIndexed { i, c ->
                SegmentedButton(
                    selected = options.challenge == c,
                    onClick = { onChange(options.copy(challenge = c)) },
                    shape = SegmentedButtonDefaults.itemShape(i, DismissChallenge.entries.size),
                    colors = SegmentedButtonDefaults.colors(
                        activeContainerColor = MindColors.Amber, activeContentColor = MindColors.OnAmber,
                        inactiveContainerColor = Color.Transparent, inactiveContentColor = MindColors.TextPrimary,
                    ),
                ) { Text(c.label) }
            }
        }

        SectionLabel("Hands-free gesture", Modifier.padding(top = 4.dp, bottom = 0.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            AlarmGesture.entries.forEach { g ->
                FilterChip(selected = options.gesture == g, onClick = { onChange(options.copy(gesture = g)) }, label = { Text(g.label) })
            }
        }
        if (options.gesture != AlarmGesture.NONE) {
            Text(
                "The motion sensor listens only while an alarm is ringing." +
                    if (!options.gesture.snoozes) " A dismiss gesture skips the challenge." else "",
                style = MaterialTheme.typography.bodySmall,
                color = MindColors.TextSecondary,
            )
        }
    }
}

/** Alarm Settings: defaults for new alarms plus the permissions reliable alarms need. */
@Composable
fun AlarmSettingsScreen(onBack: () -> Unit) {
    val vm = containerViewModel { ClockViewModel(it) }
    val prefs by vm.prefs.collectAsStateWithLifecycle()
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") }
            Text("Alarm settings", style = MaterialTheme.typography.headlineMedium)
        }
        ClockPermissionCard(showWhenAllGranted = true)
        MindCard {
            SectionLabel("Defaults for new alarms")
            AlarmOptionsEditor(prefs.defaults) { vm.setDefaults(it) }
        }
        MindCard {
            SectionLabel("Private & offline")
            Text(
                "Alarms are scheduled with Android's own alarm clock service and ring from your phone. Nothing is synced or sent anywhere.",
                style = MaterialTheme.typography.bodyMedium,
                color = MindColors.TextSecondary,
            )
        }
        Spacer(Modifier.height(16.dp))
    }
}

/** Exact alarms, full-screen alarms and notifications: what alarms need to ring reliably on Android 12–15. */
@Composable
fun ClockPermissionCard(showWhenAllGranted: Boolean = false) {
    val context = LocalContext.current
    var exact by remember { mutableStateOf(true) }
    var fullScreen by remember { mutableStateOf(true) }
    var notifications by remember { mutableStateOf(true) }
    LifecycleResumeEffect(Unit) {
        exact = ClockPermissions.canScheduleExact(context)
        fullScreen = ClockPermissions.canUseFullScreen(context)
        notifications = ClockPermissions.notificationsOk(context)
        onPauseOrDispose { }
    }
    val allOk = exact && fullScreen && notifications
    if (allOk && !showWhenAllGranted) return
    MindCard {
        SectionLabel(if (allOk) "Alarm permissions" else "Make alarms reliable")
        PermissionLine("Exact alarms", "Ring at the exact minute, even in battery saver", exact) {
            context.startActivity(ClockPermissions.exactAlarmSettings(context))
        }
        PermissionLine("Full-screen alarms", "Show the ring screen over the lock screen", fullScreen) {
            context.startActivity(ClockPermissions.fullScreenSettings(context))
        }
        PermissionLine("Notifications", "Snooze/dismiss controls, reminders and timer chimes", notifications) {
            context.startActivity(Permissions.notificationSettingsIntent(context))
        }
    }
}

@Composable
private fun PermissionLine(title: String, purpose: String, granted: Boolean, onFix: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(
            if (granted) Icons.Rounded.CheckCircle else Icons.Rounded.ErrorOutline, null,
            tint = if (granted) MindColors.Good else MindColors.Caution,
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(purpose, style = MaterialTheme.typography.bodySmall, color = MindColors.TextSecondary)
        }
        if (!granted) TextButton(onClick = onFix) { Text("Allow") }
    }
}
