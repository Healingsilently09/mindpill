@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package com.mindpill.app.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mindpill.app.data.settings.AppSettings
import com.mindpill.app.data.settings.PillSize
import com.mindpill.app.data.settings.ThemeMode
import com.mindpill.app.domain.BuiltInBlocklist
import com.mindpill.app.domain.MoodCalculator
import com.mindpill.app.service.FloatingOverlayService
import com.mindpill.app.ui.SettingsViewModel
import com.mindpill.app.ui.components.*
import com.mindpill.app.ui.containerViewModel
import com.mindpill.app.ui.theme.MindColors
import com.mindpill.app.ui.theme.color
import com.mindpill.app.util.DeviceAdmin
import com.mindpill.app.util.Permissions
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import com.mindpill.app.widget.MindPillWidgetProvider
import kotlin.math.roundToInt

@Composable
fun SettingsScreen(onBack: () -> Unit, onRunWizard: () -> Unit) {
    val vm = containerViewModel { SettingsViewModel(it) }
    val settings by vm.settings.collectAsStateWithLifecycle()
    val s = settings ?: return
    val context = LocalContext.current
    val gate = rememberStrictGate(s.strictLock)
    val shieldGate = rememberStrictGate(s.strictLock || s.shieldStrict)
    // Turning Uninstall Protection off always takes the breathing countdown (plus the PIN, if set).
    val adminGate = rememberStrictGate(enabled = true)
    var adminActive by remember { mutableStateOf(DeviceAdmin.isActive(context)) }
    val adminLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        adminActive = DeviceAdmin.isActive(context)
    }
    var settingPin by remember { mutableStateOf(false) }
    if (settingPin) {
        PinSetupDialog(
            onSet = { hash ->
                vm.setLockPinHash(hash)
                settingPin = false
            },
            onCancel = { settingPin = false },
        )
    }

    var overlayOk by remember { mutableStateOf(false) }
    var accessibilityOk by remember { mutableStateOf(false) }
    var usageOk by remember { mutableStateOf(false) }
    var notificationsOk by remember { mutableStateOf(false) }
    val requestNotifications = rememberNotificationPermissionRequest { granted -> notificationsOk = granted }
    LifecycleResumeEffect(Unit) {
        overlayOk = Permissions.canDrawOverlays(context)
        accessibilityOk = Permissions.isAccessibilityEnabled(context)
        usageOk = Permissions.hasUsageAccess(context)
        adminActive = DeviceAdmin.isActive(context)
        notificationsOk = Permissions.hasNotificationPermission(context)
        onPauseOrDispose { }
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") }
            Text("Settings", style = MaterialTheme.typography.headlineMedium)
        }

        // Appearance
        MindCard {
            SectionLabel("Appearance")
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                ThemeMode.entries.forEachIndexed { i, mode ->
                    SegmentedButton(
                        selected = s.themeMode == mode,
                        onClick = { vm.setThemeMode(mode) },
                        shape = SegmentedButtonDefaults.itemShape(i, ThemeMode.entries.size),
                        colors = SegmentedButtonDefaults.colors(
                            activeContainerColor = MindColors.Amber,
                            activeContentColor = MindColors.OnAmber,
                            inactiveContainerColor = Color.Transparent,
                            inactiveContentColor = MindColors.TextPrimary,
                        ),
                        icon = {},
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                when (mode) {
                                    ThemeMode.SYSTEM -> Icons.Rounded.BrightnessAuto
                                    ThemeMode.DAY -> Icons.Rounded.LightMode
                                    ThemeMode.NIGHT -> Icons.Rounded.DarkMode
                                },
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(mode.label)
                        }
                    }
                }
            }
        }

        // Daily limit
        MindCard {
            SectionLabel("Quick-browse limit · Reels & Shorts")
            DailyLimitPicker(
                current = s.dailyLimit,
                parse = vm::parseDailyLimit,
                onApply = { v ->
                    val commit = { vm.setDailyLimit(v) { MindPillWidgetProvider.requestUpdate(context) } }
                    when {
                        v > s.dailyLimit -> gate.request("Raise your daily limit to $v") { commit() }
                        v < s.dailyLimit -> commit()
                    }
                },
            )
        }

        // Deep-dive limit (long-form video)
        MindCard {
            ToggleRow(
                Icons.Rounded.SmartDisplay, "Deep-dive limit",
                "Regular YouTube videos, timed separately from Shorts",
                s.longVideoLimitEnabled,
                { on -> if (on) vm.setLongVideoLimit(true) else gate.request("Turn off the deep-dive limit") { vm.setLongVideoLimit(false) } },
                tint = MindColors.YouTube,
            )
            Spacer(Modifier.height(12.dp))
            LongVideoMinutesPicker(
                current = s.longVideoLimitMinutes,
                enabled = s.longVideoLimitEnabled,
                onApply = { v ->
                    if (v > s.longVideoLimitMinutes && s.longVideoLimitEnabled) {
                        gate.request("Raise your deep-dive limit to ${v}m") { vm.setLongVideoMinutes(v) }
                    } else if (v != s.longVideoLimitMinutes) {
                        vm.setLongVideoMinutes(v)
                    }
                },
            )
        }

        // Floating pill
        MindCard {
            ToggleRow(
                Icons.Rounded.BubbleChart, "Floating pill",
                if (overlayOk) "Live counter over Reels & Shorts" else "Needs the overlay permission",
                s.pillEnabled,
                { on ->
                    vm.setPillEnabled(on)
                    if (on) FloatingOverlayService.start(context) else FloatingOverlayService.stop(context)
                },
            )
            Spacer(Modifier.height(12.dp))
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                PillSize.entries.forEachIndexed { i, size ->
                    SegmentedButton(
                        selected = s.pillSize == size,
                        onClick = { vm.setPillSize(size) },
                        shape = SegmentedButtonDefaults.itemShape(i, PillSize.entries.size),
                        colors = SegmentedButtonDefaults.colors(activeContainerColor = MindColors.Amber, activeContentColor = MindColors.OnAmber, inactiveContainerColor = Color.Transparent, inactiveContentColor = MindColors.TextPrimary),
                    ) { Text(size.label) }
                }
            }
        }

        // Mood preview
        MindCard {
            SectionLabel("Brain mood preview")
            var preview by remember { mutableFloatStateOf(0.3f) }
            val mood = MoodCalculator.moodForFraction(preview)
            Row(verticalAlignment = Alignment.CenterVertically) {
                BrainMascot(mood, size = 96.dp)
                Spacer(Modifier.width(12.dp))
                Column {
                    Text(mood.label, style = MaterialTheme.typography.titleLarge, color = MoodCalculator.statusFor(mood).color())
                    Text("at ${(preview * 100).roundToInt()}% of your limit", style = MaterialTheme.typography.bodySmall, color = MindColors.TextSecondary)
                }
            }
            Slider(
                value = preview, onValueChange = { preview = it }, valueRange = 0f..1.2f,
                colors = SliderDefaults.colors(thumbColor = MindColors.Amber, activeTrackColor = MindColors.Amber, inactiveTrackColor = MindColors.Track),
            )
        }

        // Permissions
        MindCard {
            SectionLabel("Permissions")
            PermissionRow("Display over apps", "Floating pill", overlayOk) { context.startActivity(Permissions.overlaySettingsIntent(context)) }
            if (Permissions.needsNotificationPermission) {
                PermissionRow("Notifications", "Silent notification for the pill", notificationsOk, requestNotifications)
            }
            PermissionRow("Accessibility", "Counting, locks & 18+ Shield", accessibilityOk) { context.startActivity(Permissions.accessibilitySettingsIntent()) }
            PermissionRow("Usage access", "App time on Progress (optional)", usageOk) { context.startActivity(Permissions.usageAccessSettingsIntent()) }
            Spacer(Modifier.height(8.dp))
            OutlinedButton(onClick = onRunWizard, modifier = Modifier.fillMaxWidth()) { Text("Run setup wizard") }
        }

        // Uninstall Protection (policy-free device admin)
        MindCard {
            ToggleRow(
                Icons.Rounded.AdminPanelSettings, "Uninstall Protection",
                if (adminActive) "On · MindPill can't be uninstalled until you switch this off"
                else "Off · Device Admin stops impulsive uninstalls (no other admin powers)",
                adminActive,
                { on ->
                    if (on) {
                        adminLauncher.launch(DeviceAdmin.enableIntent(context))
                    } else {
                        adminGate.request("Turn off Uninstall Protection") {
                            DeviceAdmin.disable(context)
                            adminActive = false
                        }
                    }
                },
            )
        }

        // Optional Settings & Lock PIN
        MindCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(42.dp).clip(RoundedCornerShape(14.dp)).background(MindColors.Accent.copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center,
                ) { Icon(Icons.Rounded.Pin, contentDescription = null, tint = MindColors.Accent) }
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text("Settings & Lock PIN", style = MaterialTheme.typography.titleMedium)
                    Text(
                        if (s.lockPinHash != null) "On · needed to turn off blocks, Strict Lock, the 18+ Shield or Uninstall Protection"
                        else "Optional 4-digit PIN for turning off blocks, Strict Lock, the 18+ Shield or Uninstall Protection",
                        style = MaterialTheme.typography.bodySmall,
                        color = MindColors.TextSecondary,
                    )
                }
            }
            Spacer(Modifier.height(12.dp))
            if (s.lockPinHash == null) {
                FilledTonalButton(onClick = { settingPin = true }, modifier = Modifier.fillMaxWidth()) { Text("Set a PIN") }
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedButton(onClick = { gate.request("Change your PIN") { settingPin = true } }, modifier = Modifier.weight(1f)) { Text("Change PIN") }
                    OutlinedButton(onClick = { gate.request("Remove your PIN") { vm.setLockPinHash(null) } }, modifier = Modifier.weight(1f)) { Text("Remove PIN") }
                }
            }
        }

        // 18+ Shield
        MindCard {
            ToggleRow(
                Icons.Rounded.Shield, "18+ Shield",
                "${BuiltInBlocklist.domains.size} sites + ${BuiltInBlocklist.keywords.size + BuiltInBlocklist.substrings.size} keywords built in, offline",
                s.shieldEnabled,
                { on -> if (on) vm.setShield(true) else shieldGate.request("Turn off the 18+ Shield") { vm.setShield(false) } },
            )
            Spacer(Modifier.height(12.dp))
            ToggleRow(
                Icons.Rounded.Timer, "Strict countdown lock",
                "Shield screen and Shield changes wait 30 seconds",
                s.shieldStrict,
                { on -> if (on) vm.setShieldStrict(true) else shieldGate.request("Turn off the Shield countdown") { vm.setShieldStrict(false) } },
            )
            Spacer(Modifier.height(16.dp))
            EntryList(
                title = "Custom keywords",
                placeholder = "Add a word or phrase",
                items = s.shieldKeywords,
                onAdd = vm::addKeyword,
                onRemove = { k -> shieldGate.request("Remove \"$k\"") { vm.removeKeyword(k) } },
            )
            Spacer(Modifier.height(12.dp))
            EntryList(
                title = "Custom domains",
                placeholder = "example.com",
                items = s.shieldDomains,
                onAdd = vm::addDomain,
                onRemove = { d -> shieldGate.request("Remove $d") { vm.removeDomain(d) } },
            )
        }

        MindCard {
            SectionLabel("Privacy")
            Text(
                "MindPill has no internet permission and no ads. Your counts, schedules and Shield lists live only in this phone's storage, and are excluded from cloud backups.",
                style = MaterialTheme.typography.bodyMedium,
                color = MindColors.TextSecondary,
            )
        }
        Spacer(Modifier.height(16.dp))
    }
}

@Composable
private fun PermissionRow(title: String, purpose: String, granted: Boolean, onGrant: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(
            if (granted) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked, null,
            tint = if (granted) MindColors.Good else MindColors.TextMuted,
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(purpose, style = MaterialTheme.typography.bodySmall, color = MindColors.TextSecondary)
        }
        if (!granted) TextButton(onClick = onGrant) { Text("Grant") }
    }
}

@Composable
private fun EntryList(title: String, placeholder: String, items: Set<String>, onAdd: (String) -> Boolean, onRemove: (String) -> Unit) {
    var text by remember { mutableStateOf("") }
    var error by remember { mutableStateOf(false) }
    val submit = {
        if (text.isNotBlank()) {
            val ok = onAdd(text)
            error = !ok
            if (ok) text = ""
        }
    }
    Text(title, style = MaterialTheme.typography.titleSmall)
    Spacer(Modifier.height(6.dp))
    OutlinedTextField(
        value = text,
        onValueChange = { text = it; error = false },
        placeholder = { Text(placeholder) },
        singleLine = true,
        isError = error,
        supportingText = if (error) ({ Text("That doesn't look valid") }) else null,
        trailingIcon = { IconButton(onClick = submit) { Icon(Icons.Rounded.Add, "Add") } },
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { submit() }),
        modifier = Modifier.fillMaxWidth(),
    )
    if (items.isNotEmpty()) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items.sorted().forEach { item ->
                InputChip(
                    selected = false,
                    onClick = { onRemove(item) },
                    label = { Text(item) },
                    trailingIcon = { Icon(Icons.Rounded.Close, "Remove $item", Modifier.size(16.dp)) },
                )
            }
        }
    }
}

/** Daily swipe limit: −/+ steppers, quick presets, and a custom number input (1–999). */
@Composable
private fun DailyLimitPicker(current: Int, parse: (String) -> Int?, onApply: (Int) -> Unit) {
    var input by remember(current) { mutableStateOf(current.toString()) }
    val parsed = parse(input)
    val invalid = input.isNotEmpty() && parsed == null
    val focus = LocalFocusManager.current
    val submit: () -> Unit = {
        if (parsed != null) {
            onApply(parsed)
            focus.clearFocus()
        }
    }

    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        FilledTonalIconButton(onClick = { onApply(current - 1) }, enabled = current > AppSettings.MIN_LIMIT) {
            Icon(Icons.Rounded.Remove, "One fewer reel per day")
        }
        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
            Text("$current", style = MaterialTheme.typography.displayMedium, fontWeight = FontWeight.Bold, color = MindColors.Gold)
            Text("reels & shorts a day", style = MaterialTheme.typography.bodySmall, color = MindColors.TextSecondary)
        }
        FilledTonalIconButton(onClick = { onApply(current + 1) }, enabled = current < AppSettings.MAX_LIMIT) {
            Icon(Icons.Rounded.Add, "One more reel per day")
        }
    }
    Spacer(Modifier.height(12.dp))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        AppSettings.LIMIT_PRESETS.forEach { preset ->
            FilterChip(selected = current == preset, onClick = { onApply(preset) }, label = { Text("$preset") })
        }
    }
    Spacer(Modifier.height(8.dp))
    OutlinedTextField(
        value = input,
        onValueChange = { input = it.filter(Char::isDigit).take(3) },
        label = { Text("Custom daily limit") },
        singleLine = true,
        isError = invalid,
        supportingText = { Text(if (invalid) "Enter a number from ${AppSettings.MIN_LIMIT} to ${AppSettings.MAX_LIMIT}" else "Any number from ${AppSettings.MIN_LIMIT} to ${AppSettings.MAX_LIMIT}") },
        trailingIcon = {
            TextButton(onClick = submit, enabled = parsed != null && parsed != current) { Text("Set") }
        },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { submit() }),
        modifier = Modifier.fillMaxWidth(),
    )
}

/** Minutes per day of long-form video: −/+ 5-minute steps and quick presets. */
@Composable
private fun LongVideoMinutesPicker(current: Int, enabled: Boolean, onApply: (Int) -> Unit) {
    val step = 5
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        FilledTonalIconButton(onClick = { onApply((current - step).coerceAtLeast(AppSettings.MIN_LONG_MINUTES)) }, enabled = current > AppSettings.MIN_LONG_MINUTES) {
            Icon(Icons.Rounded.Remove, "Five fewer minutes per day")
        }
        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                "${current}m",
                style = MaterialTheme.typography.displaySmall,
                fontWeight = FontWeight.Bold,
                color = if (enabled) MindColors.Gold else MindColors.TextMuted,
            )
            Text("of long videos a day", style = MaterialTheme.typography.bodySmall, color = MindColors.TextSecondary)
        }
        FilledTonalIconButton(onClick = { onApply((current + step).coerceAtMost(AppSettings.MAX_LONG_MINUTES)) }, enabled = current < AppSettings.MAX_LONG_MINUTES) {
            Icon(Icons.Rounded.Add, "Five more minutes per day")
        }
    }
    Spacer(Modifier.height(8.dp))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        AppSettings.LONG_PRESETS.forEach { preset ->
            FilterChip(selected = current == preset, onClick = { onApply(preset) }, label = { Text("${preset}m") })
        }
    }
}
