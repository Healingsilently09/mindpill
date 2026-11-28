package com.mindpill.app.clock

import android.graphics.Color as AndroidColor
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Backspace
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Snooze
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.mindpill.app.domain.BrainMood
import com.mindpill.app.domain.clock.DismissChallenge
import com.mindpill.app.domain.clock.MathPuzzle
import com.mindpill.app.domain.clock.ScramblePuzzle
import com.mindpill.app.ui.components.BrainMascot
import com.mindpill.app.ui.components.GlassBackground
import com.mindpill.app.ui.components.fluidPress
import com.mindpill.app.ui.components.glass
import com.mindpill.app.ui.theme.MindColors
import com.mindpill.app.ui.theme.MindPillTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

/** Full-screen ring UI: shows over the lock screen, turns the screen on, and can't be backed out of. */
class AlarmRingActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(SystemBarStyle.dark(AndroidColor.TRANSPARENT), SystemBarStyle.dark(AndroidColor.TRANSPARENT))
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON)
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = Unit // snooze or dismiss only
        })

        // Close once ringing ends (dismissed, snoozed, auto-silenced, or from the notification).
        lifecycleScope.launch {
            var seen = false
            launch {
                delay(START_GRACE_MS)
                if (!seen && AlarmRingState.ringing.value == null) finish()
            }
            AlarmRingState.ringing.collect { r ->
                if (r != null) seen = true else if (seen) finish()
            }
        }

        setContent {
            MindPillTheme(dark = true) {
                GlassBackground {
                    AlarmRingScreen(
                        onSnooze = { AlarmRingService.command(this@AlarmRingActivity, ClockActions.SNOOZE) },
                        onDismiss = { AlarmRingService.command(this@AlarmRingActivity, ClockActions.DISMISS) },
                    )
                }
            }
        }
    }

    private companion object {
        const val START_GRACE_MS = 4_000L
    }
}

private val TIME = DateTimeFormatter.ofPattern("h:mm")
private val AMPM = DateTimeFormatter.ofPattern("a")

@Composable
private fun AlarmRingScreen(onSnooze: () -> Unit, onDismiss: () -> Unit) {
    val ringing by AlarmRingState.ringing.collectAsStateWithLifecycle()
    val r = ringing
    // Minute-aligned clock, only while this screen is visible.
    val now by produceState(LocalTime.now()) {
        while (true) {
            value = LocalTime.now()
            delay(60_000L - (System.currentTimeMillis() % 60_000L))
        }
    }
    Column(
        Modifier.fillMaxSize().safeDrawingPadding().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Spacer(Modifier.height(24.dp))
            Row(verticalAlignment = Alignment.Bottom) {
                Text(now.format(TIME), fontSize = 76.sp, fontWeight = FontWeight.Bold, color = MindColors.TextPrimary)
                Spacer(Modifier.size(8.dp))
                Text(now.format(AMPM), style = MaterialTheme.typography.titleLarge, color = MindColors.TextSecondary, modifier = Modifier.padding(bottom = 14.dp))
            }
            Text(r?.alarm?.displayLabel ?: "Alarm", style = MaterialTheme.typography.headlineSmall, color = MindColors.Gold)
            Spacer(Modifier.height(12.dp))
            BrainMascot(BrainMood.FOCUSED, size = 150.dp)
        }

        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            if (r != null && r.canSnooze) {
                val interaction = remember { MutableInteractionSource() }
                Row(
                    Modifier
                        .fluidPress(interaction)
                        .glass(RoundedCornerShape(28.dp), strong = true)
                        .clickable(interactionSource = interaction, indication = ripple(), onClick = onSnooze)
                        .padding(horizontal = 28.dp, vertical = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Rounded.Snooze, null, tint = MindColors.Gold)
                    Spacer(Modifier.size(10.dp))
                    Text(
                        "Snooze ${r.alarm.snoozeMinutes} min · ${r.snoozesLeft} left",
                        style = MaterialTheme.typography.titleMedium,
                        color = MindColors.TextPrimary,
                    )
                }
                Spacer(Modifier.height(20.dp))
            }
            when (r?.alarm?.challenge ?: DismissChallenge.SLIDE) {
                DismissChallenge.SLIDE -> SlideToDismiss(onDismiss)
                DismissChallenge.SCRAMBLE -> ScrambleChallenge(onDismiss)
                DismissChallenge.MATH -> MathChallenge(onDismiss)
            }
            Spacer(Modifier.height(12.dp))
        }
    }
}

/** Drag the thumb to the end to dismiss; it springs back if released early. */
@Composable
private fun SlideToDismiss(onDismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    val offset = remember { Animatable(0f) }
    var done by remember { mutableStateOf(false) }
    val thumb = 64.dp
    BoxWithConstraints(
        Modifier.fillMaxWidth().height(thumb + 8.dp).glass(CircleShape, strong = true).padding(4.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        val maxPx = with(LocalDensity.current) { (maxWidth - thumb).toPx() }.coerceAtLeast(1f)
        Text(
            "Slide to dismiss",
            Modifier.fillMaxWidth().graphicsLayer { alpha = 1f - (offset.value / maxPx) },
            textAlign = TextAlign.Center,
            style = MaterialTheme.typography.titleMedium,
            color = MindColors.TextSecondary,
        )
        Box(
            Modifier
                .offset { IntOffset(offset.value.roundToInt(), 0) }
                .size(thumb)
                .clip(CircleShape)
                .background(MindColors.Amber)
                .semantics { contentDescription = "Slide to dismiss the alarm" }
                .draggable(
                    orientation = Orientation.Horizontal,
                    state = rememberDraggableState { delta -> scope.launch { offset.snapTo((offset.value + delta).coerceIn(0f, maxPx)) } },
                    onDragStopped = {
                        if (offset.value >= maxPx * 0.88f && !done) {
                            done = true
                            offset.animateTo(maxPx, spring(stiffness = Spring.StiffnessMedium))
                            onDismiss()
                        } else {
                            offset.animateTo(0f, spring(dampingRatio = 0.6f, stiffness = Spring.StiffnessMediumLow))
                        }
                    },
                ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Rounded.ChevronRight, null, tint = MindColors.OnAmber, modifier = Modifier.size(34.dp))
        }
    }
}

/** Tap the scrambled letter tiles in order to spell the word. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ScrambleChallenge(onDismiss: () -> Unit) {
    var puzzle by remember { mutableStateOf(ScramblePuzzle.random()) }
    val tapped = remember { mutableStateListOf<Int>() }
    val shake = remember { Animatable(0f) }
    val attempt = puzzle.attemptFrom(tapped)

    LaunchedEffect(attempt) {
        if (attempt.length < puzzle.word.length) return@LaunchedEffect
        if (puzzle.check(attempt)) {
            onDismiss()
        } else {
            shake.animateTo(0f, spring(dampingRatio = 0.18f, stiffness = Spring.StiffnessMedium), initialVelocity = 2400f)
            tapped.clear()
        }
    }

    Column(Modifier.fillMaxWidth().glass(RoundedCornerShape(28.dp), strong = true).padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text("Unscramble to dismiss", style = MaterialTheme.typography.titleMedium, color = MindColors.TextSecondary)
        Spacer(Modifier.height(10.dp))
        Text(
            puzzle.word.indices.joinToString(" ") { i -> attempt.getOrNull(i)?.toString() ?: "_" },
            Modifier.graphicsLayer { translationX = shake.value },
            style = MaterialTheme.typography.headlineMedium,
            color = MindColors.Gold,
            fontWeight = FontWeight.Bold,
        )
        Spacer(Modifier.height(16.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            puzzle.tiles.forEachIndexed { i, ch ->
                val used = i in tapped
                Box(
                    Modifier
                        .size(48.dp)
                        .glass(RoundedCornerShape(14.dp), elevation = 2.dp)
                        .clickable(enabled = !used) { tapped.add(i) }
                        .graphicsLayer { alpha = if (used) 0.3f else 1f },
                    contentAlignment = Alignment.Center,
                ) { Text(ch.toString(), style = MaterialTheme.typography.titleLarge, color = MindColors.TextPrimary) }
            }
        }
        Spacer(Modifier.height(8.dp))
        Row {
            TextButton(onClick = { if (tapped.isNotEmpty()) tapped.removeAt(tapped.lastIndex) }) { Text("Undo") }
            TextButton(onClick = { tapped.clear(); puzzle = ScramblePuzzle.random() }) { Text("New word") }
        }
    }
}

/** Solve a quick sum to dismiss. */
@Composable
private fun MathChallenge(onDismiss: () -> Unit) {
    val puzzle = remember { MathPuzzle.random() }
    var entry by remember { mutableStateOf("") }
    val shake = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val submit = {
        if (puzzle.check(entry)) {
            onDismiss()
        } else {
            entry = ""
            scope.launch { shake.animateTo(0f, spring(dampingRatio = 0.18f, stiffness = Spring.StiffnessMedium), initialVelocity = 2400f) }
        }
    }
    Column(Modifier.fillMaxWidth().glass(RoundedCornerShape(28.dp), strong = true).padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text("Solve to dismiss", style = MaterialTheme.typography.titleMedium, color = MindColors.TextSecondary)
        Text("${puzzle.prompt} = ${entry.ifEmpty { "?" }}", Modifier.graphicsLayer { translationX = shake.value }, style = MaterialTheme.typography.headlineMedium, color = MindColors.Gold, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(12.dp))
        val rows = listOf(listOf("1", "2", "3"), listOf("4", "5", "6"), listOf("7", "8", "9"), listOf("⌫", "0", "OK"))
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            rows.forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    row.forEach { key ->
                        Box(
                            Modifier
                                .size(width = 76.dp, height = 52.dp)
                                .glass(RoundedCornerShape(16.dp), elevation = 2.dp)
                                .clickable {
                                    when (key) {
                                        "⌫" -> entry = entry.dropLast(1)
                                        "OK" -> submit()
                                        else -> if (entry.length < 5) entry += key
                                    }
                                }
                                .semantics { contentDescription = if (key == "⌫") "Delete" else key },
                            contentAlignment = Alignment.Center,
                        ) {
                            if (key == "⌫") {
                                Icon(Icons.AutoMirrored.Rounded.Backspace, null, tint = MindColors.TextSecondary)
                            } else {
                                Text(key, style = MaterialTheme.typography.titleLarge, color = if (key == "OK") MindColors.Accent else MindColors.TextPrimary)
                            }
                        }
                    }
                }
            }
        }
    }
}
