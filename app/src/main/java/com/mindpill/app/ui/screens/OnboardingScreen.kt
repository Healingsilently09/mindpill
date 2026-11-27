package com.mindpill.app.ui.screens

import androidx.compose.animation.AnimatedContent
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
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.mindpill.app.domain.BrainMood
import com.mindpill.app.service.FloatingOverlayService
import com.mindpill.app.ui.SettingsViewModel
import com.mindpill.app.ui.components.BrainMascot
import com.mindpill.app.ui.containerViewModel
import com.mindpill.app.ui.theme.MindColors
import com.mindpill.app.util.Permissions

private enum class Step { WELCOME, OVERLAY, ACCESSIBILITY, USAGE, DONE }

@Composable
fun OnboardingScreen(onDone: () -> Unit) {
    val vm = containerViewModel { SettingsViewModel(it) }
    val context = LocalContext.current
    var step by rememberSaveable { mutableStateOf(Step.WELCOME) }
    var overlayOk by remember { mutableStateOf(false) }
    var accessibilityOk by remember { mutableStateOf(false) }
    var usageOk by remember { mutableStateOf(false) }
    LifecycleResumeEffect(Unit) {
        overlayOk = Permissions.canDrawOverlays(context)
        accessibilityOk = Permissions.isAccessibilityEnabled(context)
        usageOk = Permissions.hasUsageAccess(context)
        onPauseOrDispose { }
    }
    val next = { step = Step.entries[(step.ordinal + 1).coerceAtMost(Step.entries.lastIndex)] }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(Modifier.padding(top = 8.dp, bottom = 24.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Step.entries.forEach {
                Box(
                    Modifier.size(if (it == step) 24.dp else 8.dp, 8.dp).clip(CircleShape)
                        .background(if (it.ordinal <= step.ordinal) MindColors.Amber else MindColors.Track),
                )
            }
        }
        AnimatedContent(targetState = step, label = "step") { current ->
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                when (current) {
                    Step.WELCOME -> StepContent(
                        BrainMood.HAPPY, "Meet your Brain",
                        "MindPill helps you scroll Reels & Shorts on purpose, not on autopilot. It counts every swipe, locks feeds when you ask, and shields you from 18+ content.\n\n100% offline. Zero ads. No account. Your data never leaves this phone.",
                    )
                    Step.OVERLAY -> PermissionStep(
                        BrainMood.FOCUSED, "Floating pill",
                        "Allow \"Display over other apps\" so a small Brain pill can show your live count while you watch Reels or Shorts.",
                        overlayOk,
                    ) { context.startActivity(Permissions.overlaySettingsIntent(context)) }
                    Step.ACCESSIBILITY -> PermissionStep(
                        BrainMood.WORRIED, "Accessibility service",
                        "MindPill uses Accessibility to detect Instagram Reels and YouTube Shorts swipes and watch time, enforce your locks, and read browser address bars and page titles for the 18+ Shield.\n\nEverything is processed on-device. Nothing is recorded except your own counts, and nothing is ever sent anywhere (the app cannot even access the internet).\n\nOn the next screen, open \"Installed apps\" → MindPill → turn it on.",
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
        if (step == Step.DONE) {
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

@Composable
private fun StepContent(mood: BrainMood, title: String, body: String) {
    BrainMascot(mood, size = 180.dp)
    Spacer(Modifier.height(24.dp))
    Text(title, style = MaterialTheme.typography.headlineMedium, textAlign = TextAlign.Center)
    Spacer(Modifier.height(12.dp))
    Text(body, style = MaterialTheme.typography.bodyLarge, color = MindColors.TextSecondary, textAlign = TextAlign.Center)
}

@Composable
private fun PermissionStep(mood: BrainMood, title: String, body: String, granted: Boolean, onGrant: () -> Unit) {
    StepContent(mood, title, body)
    Spacer(Modifier.height(24.dp))
    if (granted) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.CheckCircle, null, tint = MindColors.Good)
            Spacer(Modifier.width(8.dp))
            Text("Granted", color = MindColors.Good, style = MaterialTheme.typography.titleMedium)
        }
    } else {
        OutlinedButton(onClick = onGrant, modifier = Modifier.fillMaxWidth()) { Text("Open settings") }
    }
}
