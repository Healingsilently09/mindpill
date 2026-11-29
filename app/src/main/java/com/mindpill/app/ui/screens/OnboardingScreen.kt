package com.mindpill.app.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.font.FontWeight
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mindpill.app.account.AuthErrors
import com.mindpill.app.account.AuthState
import com.mindpill.app.account.GoogleAuthHelper
import com.mindpill.app.account.SyncStatus
import com.mindpill.app.appContainer
import kotlinx.coroutines.launch
import com.mindpill.app.domain.BrainMood
import com.mindpill.app.service.FloatingOverlayService
import com.mindpill.app.ui.SettingsViewModel
import com.mindpill.app.ui.components.BrainMascot
import com.mindpill.app.ui.components.rememberNotificationPermissionRequest
import com.mindpill.app.ui.containerViewModel
import com.mindpill.app.ui.theme.MindColors
import com.mindpill.app.ui.theme.MindMotion
import com.mindpill.app.util.Permissions
import com.mindpill.app.util.SystemChecks
import com.mindpill.app.util.rememberSystemCheck

private enum class Step { ACCOUNT, WELCOME, OVERLAY, NOTIFICATIONS, ACCESSIBILITY, USAGE, DONE }

/**
 * The first-run wizard. With [offerSignIn] (the very first launch) it opens with an optional
 * Google sign-in, so a new phone can restore its encrypted backup right away; "Continue offline"
 * skips it and everything works without an account. The step is left out when the build has no
 * Firebase project, and when the wizard is re-run from Settings (Account lives there).
 */
@Composable
fun OnboardingScreen(onDone: () -> Unit, offerSignIn: Boolean = false) {
    val vm = containerViewModel { SettingsViewModel(it) }
    val context = LocalContext.current
    val auth = context.appContainer.auth
    val authState by auth.state.collectAsStateWithLifecycle()
    val authError by auth.error.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var signInError by remember { mutableStateOf<String?>(null) }
    fun runAuth(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        signInError = null
        scope.launch {
            try {
                block()
            } catch (e: Exception) {
                signInError = AuthErrors.readable(e)
            } finally {
                busy = false
            }
        }
    }
    // Decided once, so the steps don't shift under you (e.g. when sign-in completes).
    val withAccount = rememberSaveable { offerSignIn && auth.state.value !is AuthState.NotConfigured }
    /** The notification step only exists where Android asks for it at runtime (13+). */
    val steps = remember(withAccount) {
        Step.entries.filter {
            (it != Step.NOTIFICATIONS || Permissions.needsNotificationPermission) && (it != Step.ACCOUNT || withAccount)
        }
    }
    var step by rememberSaveable { mutableStateOf(steps.first()) }
    // Binder checks, read off the main thread every time the wizard resumes.
    val overlayOk by rememberSystemCheck(SystemChecks.OVERLAY, default = false)
    val accessibilityOk by rememberSystemCheck(SystemChecks.ACCESSIBILITY, default = false)
    val usageOk by rememberSystemCheck(SystemChecks.USAGE, default = false)
    var notificationsOk by rememberSystemCheck(SystemChecks.NOTIFICATIONS, default = false)
    val requestNotifications = rememberNotificationPermissionRequest { granted -> notificationsOk = granted }
    val next = { step = steps[(steps.indexOf(step) + 1).coerceAtMost(steps.lastIndex)] }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            // Clear of the status bar, notch and gesture bar on every device.
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .padding(horizontal = 24.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(Modifier.padding(top = 8.dp, bottom = 24.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            steps.forEach {
                Box(
                    Modifier.size(if (it == step) 24.dp else 8.dp, 8.dp).clip(CircleShape)
                        .background(if (steps.indexOf(it) <= steps.indexOf(step)) MindColors.Amber else MindColors.Track),
                )
            }
        }
        AnimatedContent(
            targetState = step,
            transitionSpec = {
                val forward = steps.indexOf(targetState) >= steps.indexOf(initialState)
                val dir = if (forward) 1 else -1
                (slideInHorizontally(MindMotion.offset) { dir * it / 3 } + fadeIn(MindMotion.standard())) togetherWith
                    (slideOutHorizontally(MindMotion.offset) { -dir * it / 4 } + fadeOut(MindMotion.quick()))
            },
            label = "step",
        ) { current ->
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                when (current) {
                    Step.ACCOUNT -> AccountStep(
                        state = authState,
                        busy = busy,
                        onCreate = { p, c -> runAuth { auth.createBackup(p, c) } },
                        onUnlock = { p -> runAuth { auth.unlockBackup(p) } },
                        onReset = { p, c -> runAuth { auth.resetBackup(p, c) } },
                    )
                    Step.WELCOME -> StepContent(
                        BrainMood.HAPPY, "Meet your Brain",
                        "MindPill helps you scroll Reels & Shorts on purpose, not on autopilot. It counts every swipe, locks feeds when you ask, and shields you from 18+ content.\n\nWorks fully offline. Zero ads. An account is optional: you can sign in any time in Settings for an encrypted cloud backup.",
                    )
                    Step.OVERLAY -> PermissionStep(
                        BrainMood.FOCUSED, "Floating pill",
                        "Allow \"Display over other apps\" so a small Brain pill can show your live count while you watch Reels or Shorts.",
                        overlayOk,
                    ) { context.startActivity(Permissions.overlaySettingsIntent(context)) }
                    Step.NOTIFICATIONS -> PermissionStep(
                        BrainMood.HAPPY, "Notifications",
                        "Android 13 and newer asks before apps can post notifications. MindPill uses one silent notification to keep the floating pill running while you scroll. It never makes a sound or vibrates, and MindPill sends nothing else.",
                        notificationsOk,
                        actionLabel = "Allow notifications",
                        onGrant = requestNotifications,
                    )
                    Step.ACCESSIBILITY -> PermissionStep(
                        BrainMood.WORRIED, "Accessibility service",
                        "MindPill uses Accessibility to detect Instagram Reels and YouTube Shorts swipes and watch time, enforce your locks, and read browser address bars and page titles for the 18+ Shield.\n\nEverything is processed on-device. Nothing is recorded except your own counts, and what's on your screen is never sent anywhere.\n\nOn the next screen, open \"Installed apps\" → MindPill → turn it on.",
                        accessibilityOk,
                    ) { context.startActivity(Permissions.accessibilitySettingsIntent()) }
                    Step.USAGE -> PermissionStep(
                        BrainMood.FOCUSED, "Usage access (optional)",
                        "Lets the Progress screen show how long Instagram and YouTube were open each day, from Android's own on-device usage stats.",
                        usageOk,
                    ) { context.startActivity(Permissions.usageAccessSettingsIntent()) }
                    Step.DONE -> StepContent(
                        BrainMood.HAPPY, "You're all set",
                        "Set your daily limit in Settings, try a Night Lock in Blocks, and add the MindPill widget to your home screen.",
                    )
                }
            }
        }
        Spacer(Modifier.height(32.dp))
        if (step == Step.ACCOUNT) {
            (authError ?: signInError)?.let {
                Text(it, color = MindColors.Over, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
                Spacer(Modifier.height(12.dp))
            }
            when (val s = authState) {
                is AuthState.SignedIn -> {
                    if (s.sync is SyncStatus.NeedsPassphrase) {
                        // The passphrase card has its own button; restoring can also wait.
                        TextButton(onClick = next, enabled = !busy) { Text("Not now", color = MindColors.TextSecondary) }
                    } else {
                        Button(onClick = next, enabled = s.sync !is SyncStatus.Syncing, modifier = Modifier.fillMaxWidth().height(52.dp)) {
                            Text("Continue")
                        }
                    }
                }
                else -> {
                    Button(
                        onClick = {
                            val activity = context.findActivity()
                            if (activity != null) runAuth { auth.signInWithGoogle(GoogleAuthHelper.idToken(activity)) }
                        },
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth().height(52.dp),
                    ) {
                        if (busy) {
                            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = MindColors.OnAmber)
                            Spacer(Modifier.width(10.dp))
                        } else {
                            Text("G", fontWeight = FontWeight.Bold)
                            Spacer(Modifier.width(10.dp))
                        }
                        Text("Continue with Google")
                    }
                    TextButton(onClick = next, enabled = !busy) { Text("Continue offline", color = MindColors.TextSecondary) }
                }
            }
        } else if (step == Step.DONE) {
            Button(
                onClick = {
                    vm.setOnboardingDone(true)
                    FloatingOverlayService.start(context)
                    onDone()
                },
                modifier = Modifier.fillMaxWidth().height(52.dp),
            ) { Text("Start mindful scrolling") }
        } else {
            Button(onClick = next, modifier = Modifier.fillMaxWidth().height(52.dp)) {
                Text(if (step == Step.WELCOME) "Let's set up" else "Continue")
            }
            if (step != Step.WELCOME) {
                TextButton(onClick = next) { Text("Skip for now", color = MindColors.TextSecondary) }
            }
        }
    }
}

/**
 * The optional first step: sign in with Google to back up (or, on a new phone, restore) your
 * progress, end-to-end encrypted. Reuses the account screen's AuthManager and passphrase card.
 */
@Composable
private fun AccountStep(
    state: AuthState,
    busy: Boolean,
    onCreate: (String, String) -> Unit,
    onUnlock: (String) -> Unit,
    onReset: (String, String) -> Unit,
) {
    val user = (state as? AuthState.SignedIn)?.user
    val sync = (state as? AuthState.SignedIn)?.sync
    if (user == null) {
        StepContent(
            BrainMood.HAPPY, "Back up your progress?",
            "Sign in with Google to keep your counts, limits and streaks in a backup only you can read (it's end-to-end encrypted on this phone), and restore them on a new phone.\n\nIt's optional: MindPill works fully offline without an account.",
        )
        return
    }
    val who = user.displayName ?: user.email ?: "your Google account"
    when (sync) {
        is SyncStatus.NeedsPassphrase -> {
            StepContent(
                BrainMood.FOCUSED, "Signed in as $who",
                if (sync.existing) "You have a backup. Enter its passphrase to restore your progress on this phone."
                else "Choose a passphrase to encrypt your backup. Only you will be able to read it.",
            )
            Spacer(Modifier.height(20.dp))
            PassphraseCard(existing = sync.existing, busy = busy, onCreate = onCreate, onUnlock = onUnlock, onReset = onReset)
        }
        SyncStatus.Syncing -> {
            StepContent(BrainMood.FOCUSED, "Signed in as $who", "Merging this phone with your encrypted backup…")
            Spacer(Modifier.height(16.dp))
            CircularProgressIndicator(color = MindColors.Accent)
        }
        is SyncStatus.Done -> StepContent(
            BrainMood.HAPPY, "Signed in as $who",
            if (sync.result.downloaded > 0) "Your backup is restored: ${sync.result.downloadedReels} reels and the rest of your progress are back on this phone."
            else "Your progress is backed up, end-to-end encrypted.",
        )
        is SyncStatus.Failed -> StepContent(
            BrainMood.WORRIED, "Signed in as $who",
            "Couldn't reach your backup right now (${sync.message}). MindPill will try again later; you can carry on.",
        )
        else -> StepContent(BrainMood.HAPPY, "Signed in as $who", "Your backup will sync in the background.")
    }
}

@Composable
private fun StepContent(mood: BrainMood, title: String, body: String) {
    BrainMascot(mood, size = 180.dp)
    Spacer(Modifier.height(24.dp))
    Text(title, style = MaterialTheme.typography.headlineMedium, textAlign = TextAlign.Center)
    Spacer(Modifier.height(12.dp))
    Text(body, style = MaterialTheme.typography.bodyLarge, color = MindColors.TextSecondary, textAlign = TextAlign.Center)
}

@Composable
private fun PermissionStep(
    mood: BrainMood,
    title: String,
    body: String,
    granted: Boolean,
    actionLabel: String = "Open settings",
    onGrant: () -> Unit,
) {
    StepContent(mood, title, body)
    Spacer(Modifier.height(24.dp))
    if (granted) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.CheckCircle, null, tint = MindColors.Good)
            Spacer(Modifier.width(8.dp))
            Text("Granted", color = MindColors.Good, style = MaterialTheme.typography.titleMedium)
        }
    } else {
        OutlinedButton(onClick = onGrant, modifier = Modifier.fillMaxWidth()) { Text(actionLabel) }
    }
}
