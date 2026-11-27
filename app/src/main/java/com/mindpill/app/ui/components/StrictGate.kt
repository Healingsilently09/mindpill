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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
 * Strict Lock: any action that weakens protection must wait through a breathing countdown.
 * Call [request]; the action runs immediately when the gate is off.
 */
class StrictGate internal constructor(private val enabled: Boolean, private val open: (String, () -> Unit) -> Unit) {
    fun request(label: String, action: () -> Unit) {
        if (enabled) open(label, action) else action()
    }
}

@Composable
fun rememberStrictGate(enabled: Boolean, seconds: Int = STRICT_GATE_SECONDS): StrictGate {
    var pending by remember { mutableStateOf<Pair<String, () -> Unit>?>(null) }
    pending?.let { (label, action) ->
        BreathingGateDialog(
            title = label,
            seconds = seconds,
            onUnlock = {
                pending = null
                action()
            },
            onCancel = { pending = null },
        )
    }
    return remember(enabled) { StrictGate(enabled) { label, action -> pending = label to action } }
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
                    Canvas(Modifier.size(180.dp)) {
                        val r = size.minDimension / 2 * breath
                        drawCircle(Brush.radialGradient(listOf(gold.copy(alpha = 0.35f), Color.Transparent), radius = r), radius = r)
                        drawCircle(gold.copy(alpha = 0.7f), radius = r, style = Stroke(2.dp.toPx()))
                    }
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
