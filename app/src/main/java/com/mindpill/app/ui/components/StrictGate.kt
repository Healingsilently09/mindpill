package com.mindpill.app.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.mindpill.app.ui.theme.MindColors
import kotlinx.coroutines.delay

const val STRICT_GATE_SECONDS = 30

/**
 * The stored Settings & Lock PIN hash (null when no PIN is set), provided app-wide so every gate
 * can ask for it.
 */
val LocalLockPin = staticCompositionLocalOf<String?> { null }

/**
 * Protection gate for any action that weakens protection (turning off blocks, Strict Lock, the
 * 18+ Shield or Uninstall Protection, raising limits, removing entries).
 *
 * Steps, in order: the breathing countdown when [enabled] (Strict Lock), then the PIN or password when
 * one is set. With neither, the action runs immediately.
 */
class StrictGate internal constructor(
    private val countdown: Boolean,
    private val pin: Boolean,
    private val open: (String, () -> Unit, GateStep) -> Unit,
) {
    fun request(label: String, action: () -> Unit) {
        when {
            countdown -> open(label, action, GateStep.COUNTDOWN)
            pin -> open(label, action, GateStep.PIN)
            else -> action()
        }
    }
}

enum class GateStep { COUNTDOWN, PIN }

private data class PendingGate(val label: String, val action: () -> Unit, val step: GateStep)

@Composable
fun rememberStrictGate(enabled: Boolean, seconds: Int = STRICT_GATE_SECONDS): StrictGate {
    val pinHash = LocalLockPin.current
    var pending by remember { mutableStateOf<PendingGate?>(null) }
    pending?.let { p ->
        when (p.step) {
            GateStep.COUNTDOWN -> BreathingGateDialog(
                title = p.label,
                seconds = seconds,
                onUnlock = {
                    if (pinHash != null) {
                        pending = p.copy(step = GateStep.PIN)
                    } else {
                        pending = null
                        p.action()
                    }
                },
                onCancel = { pending = null },
            )
            GateStep.PIN -> PinVerifyDialog(
                title = p.label,
                pinHash = pinHash.orEmpty(),
                onVerified = {
                    pending = null
                    p.action()
                },
                onCancel = { pending = null },
            )
        }
    }
    return remember(enabled, pinHash) {
        StrictGate(countdown = enabled, pin = pinHash != null) { label, action, step -> pending = PendingGate(label, action, step) }
    }
}

@Composable
fun BreathingGateDialog(title: String, seconds: Int, onUnlock: () -> Unit, onCancel: () -> Unit) {
    var remaining by remember { mutableIntStateOf(seconds) }
    LaunchedEffect(Unit) {
        while (remaining > 0) {
            delay(1000)
            remaining--
        }
    }
    val transition = rememberInfiniteTransition(label = "breath")
    val breath by transition.animateFloat(
        initialValue = 0.6f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(4000, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "scale",
    )
    val elapsedMs = (seconds - remaining) * 1000
    val inhaling = (elapsedMs / 4000) % 2 == 0

    val gold = MindColors.Gold
    Dialog(onDismissRequest = onCancel, properties = DialogProperties(dismissOnClickOutside = false)) {
      GlassDialogContent {
        Surface(shape = RoundedCornerShape(28.dp), color = Color.Transparent, modifier = Modifier.glass(RoundedCornerShape(28.dp), strong = true, elevation = 24.dp)) {
            Column(Modifier.padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("STRICT LOCK", style = MaterialTheme.typography.labelSmall, color = MindColors.Accent)
                Spacer(Modifier.height(6.dp))
                Text(title, style = MaterialTheme.typography.titleLarge, color = MindColors.TextPrimary, textAlign = TextAlign.Center)
                Spacer(Modifier.height(20.dp))
                Box(Modifier.size(180.dp), contentAlignment = Alignment.Center) {
                    // The halo is built once and breathes by scaling its layer; the ring redraws with
                    // a cached stroke. Nothing is allocated per frame.
                    Spacer(
                        Modifier
                            .size(180.dp)
                            .graphicsLayer {
                                scaleX = breath
                                scaleY = breath
                            }
                            .drawWithCache {
                                val r = size.minDimension / 2
                                val halo = Brush.radialGradient(listOf(gold.copy(alpha = 0.35f), Color.Transparent), radius = r)
                                onDrawBehind { drawCircle(halo, radius = r) }
                            },
                    )
                    Spacer(
                        Modifier.size(180.dp).drawWithCache {
                            val ring = Stroke(2.dp.toPx())
                            val ringColor = gold.copy(alpha = 0.7f)
                            onDrawBehind { drawCircle(ringColor, radius = size.minDimension / 2 * breath, style = ring) }
                        },
                    )
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            if (remaining > 0) "${remaining}s" else "✓",
                            style = MaterialTheme.typography.displaySmall,
                            color = MindColors.Accent,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            if (remaining == 0) "Ready" else if (inhaling) "Breathe in" else "Breathe out",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MindColors.TextSecondary,
                        )
                    }
                }
                Spacer(Modifier.height(16.dp))
                Text(
                    "Still want this after a few slow breaths? Then it's a real choice, not an impulse.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MindColors.TextSecondary,
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(20.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    TextButton(onClick = onCancel) { Text("Keep it on") }
                    Button(onClick = onUnlock, enabled = remaining == 0) { Text("Unlock") }
                }
            }
        }
      }
    }
}
