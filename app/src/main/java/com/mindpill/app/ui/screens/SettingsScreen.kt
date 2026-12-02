@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package com.mindpill.app.ui.screens

import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.*
import com.mindpill.app.appContainer
import androidx.compose.foundation.clickable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mindpill.app.data.settings.AppSettings
import com.mindpill.app.data.settings.IslandMode
import com.mindpill.app.data.settings.PillSize
import com.mindpill.app.data.settings.ThemeMode
import com.mindpill.app.domain.BuiltInBlocklist
import com.mindpill.app.domain.MoodCalculator
import com.mindpill.app.domain.Platform
import com.mindpill.app.service.FloatingOverlayService
import com.mindpill.app.ui.SettingsViewModel
import com.mindpill.app.ui.components.*
import com.mindpill.app.ui.containerViewModel
import com.mindpill.app.ui.theme.MindColors
import com.mindpill.app.ui.theme.color
import com.mindpill.app.util.DeviceAdmin
import com.mindpill.app.util.Permissions
import com.mindpill.app.util.SystemChecks
import com.mindpill.app.util.rememberSystemCheck
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import com.mindpill.app.widget.MindPillWidgetProvider
import kotlin.math.roundToInt

@Composable
fun SettingsScreen(onBack: () -> Unit, onRunWizard: () -> Unit, onAccount: () -> Unit = {}) {
    val vm = containerViewModel { SettingsViewModel(it) }
    val settings by vm.settings.collectAsStateWithLifecycle()
    val s = settings ?: return
    val context = LocalContext.current
    val gate = rememberStrictGate(s.strictLock)
    val shieldGate = rememberStrictGate(s.strictLock || s.shieldStrict)
    // Turning Uninstall Protection off always takes the breathing countdown (plus the PIN, if set).
    val adminGate = rememberStrictGate(enabled = true)
    // System checks are binder calls: all read off the main thread on resume (last value cached).
    var adminActive by rememberSystemCheck(SystemChecks.ADMIN, default = false)
    val scope = rememberCoroutineScope()
    val adminLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        scope.launch { adminActive = withContext(Dispatchers.IO) { SystemChecks.read(context, SystemChecks.ADMIN) } }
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

    val overlayOk by rememberSystemCheck(SystemChecks.OVERLAY, default = false)
    val accessibilityOk by rememberSystemCheck(SystemChecks.ACCESSIBILITY, default = false)
    val usageOk by rememberSystemCheck(SystemChecks.USAGE, default = false)
    var notificationsOk by rememberSystemCheck(SystemChecks.NOTIFICATIONS, default = false)
    val requestNotifications = rememberNotificationPermissionRequest { granted -> notificationsOk = granted }

    MindScreen("Settings", "Limits, locks, privacy and appearance", onBack = onBack) {
        // Appearance
        // Optional account: Google sign-in, end-to-end encrypted cloud backup and restore.
        item("account") { AccountEntry(onAccount) }
        item("set1") {
            MindCard(contentPadding = SettingsCardPadding) {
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
                Spacer(Modifier.height(14.dp))
                GlassTranslucencySlider(s.glassTranslucency, onCommit = vm::setGlassTranslucency)
            }
        }
        // Daily limit
        // Separate daily limits: Instagram Reels and YouTube Shorts are counted and locked apart.
        Platform.entries.forEach { p ->
            item("limit-${p.name}") {
                MindCard(contentPadding = SettingsCardPadding) {
                    SectionLabel("${p.feedName} · daily limit")
                    val current = s.limitFor(p)
                    DailyLimitPicker(
                        current = current,
                        parse = vm::parseDailyLimit,
                        onApply = { v ->
                            val commit = { vm.setLimit(p, v) { MindPillWidgetProvider.requestUpdate(context) } }
                            when {
                                v > current -> gate.request("Raise your ${p.feedName} limit to $v") { commit() }
                                v < current -> commit()
                            }
                        },
                    )
                }
            }
        }
        // Deep-dive limit (long-form video)
        item("set3") {
            MindCard(contentPadding = SettingsCardPadding) {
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
        }
        // Floating pill
        item("set4") {
            MindCard(contentPadding = SettingsCardPadding) {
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
        }
        // Dynamic Island: top-centre live activity for timers and Calm audio (apart from the pill).
        item("island") {
            MindCard(contentPadding = SettingsCardPadding) {
                SectionLabel("Dynamic Island · timers & Calm")
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    IslandMode.entries.forEachIndexed { i, mode ->
                        SegmentedButton(
                            selected = s.islandMode == mode,
                            onClick = { vm.setIslandMode(mode) },
                            shape = SegmentedButtonDefaults.itemShape(i, IslandMode.entries.size),
                            colors = SegmentedButtonDefaults.colors(activeContainerColor = MindColors.Amber, activeContentColor = MindColors.OnAmber, inactiveContainerColor = Color.Transparent, inactiveContentColor = MindColors.TextPrimary),
                        ) { Text(mode.label) }
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    when (s.islandMode) {
                        IslandMode.NATIVE -> "Your phone's own live activity: Live Updates on Android 16 and media controls, shown by Samsung Now Bar, Xiaomi HyperIsland, OPPO/OnePlus/Realme Fluid Cloud or vivo Origin Island."
                        IslandMode.OVERLAY -> if (overlayOk) "MindPill's capsule at the top, below the camera cutout and clear of the Brain Pill. Notifications stay plain so your phone's island doesn't show it twice. Tap to expand."
                            else "MindPill's capsule at the top. Needs the overlay permission."
                        IslandMode.OFF -> "No island: timers and Calm show as normal notifications."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MindColors.TextSecondary,
                )
            }
        }
        // Mood preview
        item("set5") {
            MindCard(contentPadding = SettingsCardPadding) {
                SectionLabel("Brain mood preview")
                var preview by remember { mutableFloatStateOf(0.3f) }
                val mood = MoodCalculator.moodForFraction(preview)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    BrainMascot(mood, size = 80.dp)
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
        }
        // Permissions
        item("set6") {
            MindCard(contentPadding = SettingsCardPadding) {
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
        }
        // Uninstall Protection (policy-free device admin)
        item("set7") {
            MindCard(contentPadding = SettingsCardPadding) {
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
        }
        // Optional Settings & Lock PIN
        item("set8") {
            MindCard(contentPadding = SettingsCardPadding) {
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
                            else "Optional PIN (4-16 digits) or password (4-16 letters or digits) for turning off blocks, Strict Lock, the 18+ Shield or Uninstall Protection",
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
        }
        // 18+ Shield
        item("set9") {
            MindCard(contentPadding = SettingsCardPadding) {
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
                Spacer(Modifier.height(12.dp))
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
        }
        item("set10") {
            MindCard(contentPadding = SettingsCardPadding) {
                SectionLabel("Privacy")
                Text(
                    "No ads, no tracking. Without an account everything stays in this phone's storage (excluded from Android's own cloud backups). " +
                        "If you sign in, your progress is also backed up to your account, readable only by you; your PIN is never uploaded.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MindColors.TextSecondary,
                )
            }
        }
        item("diagnostics") { DiagnosticsCard() }
    }
}

/**
 * A report to send when counting or smoothness misbehaves: what the counter saw and decided
 * (view ids, positions and verdicts, never any screen text) and how smoothly each screen drew.
 * It stays on the phone until you copy it.
 */
@Composable
private fun DiagnosticsCard() {
    val context = LocalContext.current
    var report by remember { mutableStateOf(diagnosticsReport(context)) }
    var copied by remember { mutableStateOf(false) }
    MindCard(contentPadding = SettingsCardPadding) {
        SectionLabel("Diagnostics")
        Text(
            "If Reels/Shorts don't count right or a screen stutters: use the app for a minute, come back here, tap Copy report and send it to whoever helps you. " +
                "It has no captions, titles or other screen text.",
            style = MaterialTheme.typography.bodySmall,
            color = MindColors.TextSecondary,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            report.lines().takeLast(14).joinToString("\n"),
            style = MaterialTheme.typography.bodySmall.copy(fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace, fontSize = 10.sp, lineHeight = 13.sp),
            color = MindColors.TextSecondary,
        )
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilledTonalButton(onClick = {
                report = diagnosticsReport(context)
                val clipboard = context.getSystemService(android.content.ClipboardManager::class.java)
                clipboard?.setPrimaryClip(android.content.ClipData.newPlainText("MindPill diagnostics", report))
                copied = true
            }) { Text(if (copied) "Copied" else "Copy report") }
            TextButton(onClick = {
                com.mindpill.app.diagnostics.CountingLog.clear()
                com.mindpill.app.diagnostics.FrameStats.clear()
                report = diagnosticsReport(context)
                copied = false
            }) { Text("Clear") }
        }
    }
}

private fun accountLine(context: android.content.Context): String = when (val s = context.appContainer.auth.state.value) {
    com.mindpill.app.account.AuthState.NotConfigured -> "not set up in this build"
    com.mindpill.app.account.AuthState.SignedOut -> "signed out (nothing is backed up)"
    is com.mindpill.app.account.AuthState.SignedIn -> "signed in, backup " + when (val sync = s.sync) {
        is com.mindpill.app.account.SyncStatus.NeedsPassphrase -> if (sync.existing) "waiting for passphrase (restore)" else "OFF: no passphrase yet"
        is com.mindpill.app.account.SyncStatus.Failed -> "FAILED: ${sync.message}"
        is com.mindpill.app.account.SyncStatus.Done -> "ok, last at ${java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(java.util.Date(sync.at))}"
        com.mindpill.app.account.SyncStatus.Syncing -> "syncing now"
        com.mindpill.app.account.SyncStatus.Idle -> "not synced yet this session"
    }
}

private fun diagnosticsReport(context: android.content.Context): String {
    val pkg = runCatching { context.packageManager.getPackageInfo(context.packageName, 0) }.getOrNull()
    val header = listOf(
        "MindPill ${pkg?.versionName ?: "?"} · Android ${android.os.Build.VERSION.RELEASE} (API ${android.os.Build.VERSION.SDK_INT}) · ${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}",
        "Display ${"%.0f".format(com.mindpill.app.diagnostics.FrameStats.refreshHz)} Hz · counting service ${if (com.mindpill.app.LiveState.accessibilityConnected.value) "on" else "OFF"} · feed on screen: ${com.mindpill.app.LiveState.activeSurface.value?.name ?: "none"}",
        "Account: ${accountLine(context)}",
        "-- Smoothness per screen --",
    )
    val frames = com.mindpill.app.diagnostics.FrameStats.report().ifEmpty { listOf("(no frames yet)") }
    val log = com.mindpill.app.diagnostics.CountingLog.snapshot().ifEmpty { listOf("(nothing counted yet: open Reels or Shorts and swipe)") }
    return (header + frames + listOf("-- Counting log (newest last) --") + log).joinToString("\n")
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

/** Compact Settings cards: tighter padding so more fits on screen. */
private val SettingsCardPadding = 14.dp

/**
 * Clear ↔ Frosted. Dragging previews live (in memory, quantised so glass re-renders a handful of
 * times per drag); the value is saved to DataStore when the finger lifts.
 */
@Composable
private fun GlassTranslucencySlider(saved: Float, onCommit: (Float) -> Unit) {
    var value by remember(saved) { mutableFloatStateOf(saved) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Rounded.BlurOn, null, tint = MindColors.Accent, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(8.dp))
        Text("Glass translucency", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
        Text(GlassTuning.describe(value), style = MaterialTheme.typography.labelMedium, color = MindColors.TextSecondary)
    }
    Slider(
        value = value,
        onValueChange = {
            value = it
            GlassTuning.preview(it)
        },
        onValueChangeFinished = {
            onCommit(value)
            GlassTuning.endPreview(committed = value, saved = saved)
        },
        colors = SliderDefaults.colors(thumbColor = MindColors.Amber, activeTrackColor = MindColors.Amber, inactiveTrackColor = MindColors.Track),
    )
    Row(Modifier.fillMaxWidth()) {
        Text("Clear", style = MaterialTheme.typography.bodySmall, color = MindColors.TextMuted, modifier = Modifier.weight(1f))
        Text("Frosted", style = MaterialTheme.typography.bodySmall, color = MindColors.TextMuted)
    }
}

@Composable
private fun AccountEntry(onOpen: () -> Unit) {
    val auth = LocalContext.current.appContainer.auth
    val state by auth.state.collectAsStateWithLifecycle()
    MindCard(Modifier.clip(CardShape).clickable(onClickLabel = "Open account", onClick = onOpen), contentPadding = SettingsCardPadding) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.AccountCircle, null, tint = MindColors.Accent, modifier = Modifier.size(32.dp))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text("Account & cloud backup", style = MaterialTheme.typography.titleMedium)
                Text(
                    when (val s = state) {
                        com.mindpill.app.account.AuthState.NotConfigured -> "Not available in this build"
                        com.mindpill.app.account.AuthState.SignedOut -> "Sign in with Google to back up your progress, end-to-end encrypted"
                        is com.mindpill.app.account.AuthState.SignedIn -> when (val sync = s.sync) {
                            // Signed in is not backed up: nothing is uploaded until the passphrase exists.
                            is com.mindpill.app.account.SyncStatus.NeedsPassphrase ->
                                if (sync.existing) "⚠ Backup paused: tap and enter your passphrase to restore"
                                else "⚠ Backup is OFF: tap and create your passphrase"
                            is com.mindpill.app.account.SyncStatus.Failed -> "⚠ Backup failed: tap to see why"
                            is com.mindpill.app.account.SyncStatus.Done ->
                                "${s.user.email ?: "Signed in"} · backed up ${java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(java.util.Date(sync.at))}"
                            else -> s.user.email ?: "Signed in"
                        }
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MindColors.TextSecondary,
                )
            }
            Icon(Icons.Rounded.ChevronRight, null, tint = MindColors.TextSecondary)
        }
    }
}
