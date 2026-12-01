package com.mindpill.app.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchColors
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.collectLatest
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.delay
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.Animatable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mindpill.app.R
import com.mindpill.app.domain.BrainMood
import com.mindpill.app.ui.theme.MindColors
import com.mindpill.app.ui.theme.MindMotion

@get:DrawableRes
val BrainMood.drawable: Int
    get() = when (this) {
        BrainMood.HAPPY -> R.drawable.brain_happy
        BrainMood.FOCUSED -> R.drawable.brain_focused
        BrainMood.WORRIED -> R.drawable.brain_worried
        BrainMood.DIZZY -> R.drawable.brain_dizzy
    }

val CardShape = RoundedCornerShape(22.dp)

/**
 * Frosted glass card. Deliberately static: no size animation, so cards in a scrolling list never
 * re-measure or flicker as they move.
 */
@Composable
fun MindCard(
    modifier: Modifier = Modifier,
    contentPadding: Dp = 16.dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier
            .fillMaxWidth()
            .glass(CardShape)
            .padding(contentPadding),
        content = content,
    )
}

@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text.uppercase(),
        style = MaterialTheme.typography.labelSmall,
        color = MindColors.Accent,
        modifier = modifier.padding(bottom = 8.dp),
    )
}

/**
 * Animated Brain Mascot: bobs gently, sways when worried, wobbles when dizzy; mood changes pop in
 * with a spring. Idle motion is applied in the graphics layer (draw phase only), so it never
 * triggers recomposition.
 *
 * It then goes idle: after [MASCOT_AWAKE_MS] on screen it eases to rest and stays still until its
 * page comes back on screen or its mood changes. It also rests while anything scrolls, and while it moves live blur is paused. A mascot that
 * moves forever sits inside the live-blur source, so every frame would force the bars above it
 * to re-blur at the panel's full refresh rate even while nothing else on screen changes.
 */
@Composable
fun BrainMascot(mood: BrainMood, modifier: Modifier = Modifier, size: Dp = 140.dp, animate: Boolean = true) {
    val glow = MindColors.Amber
    // Only loop while the page is actually on screen (hidden tabs stay composed but go still).
    val visible = LocalPageVisible.current
    var awake by remember { mutableStateOf(true) }
    LaunchedEffect(mood, visible) {
        awake = true
        delay(MASCOT_AWAKE_MS)
        awake = false
    }
    val tracker = LocalMotionTracker.current
    // Scrolling is observed inside the animation (not read here), so a scroll starting or stopping
    // never recomposes the mascot.
    val motion = rememberIdleMotion(mood, enabled = animate && visible && awake, tracker)
    Box(modifier.size(size), contentAlignment = Alignment.Center) {
        Spacer(
            Modifier.size(size).drawWithCache {
                val halo = Brush.radialGradient(listOf(glow.copy(alpha = 0.24f), Color.Transparent))
                val radius = this.size.minDimension / 2
                onDrawBehind { drawCircle(brush = halo, radius = radius) }
            },
        )
        AnimatedContent(
            targetState = mood,
            transitionSpec = {
                (fadeIn(MindMotion.quick()) + scaleIn(MindMotion.bouncy(), initialScale = 0.82f)) togetherWith
                    fadeOut(MindMotion.quick())
            },
            label = "mood",
        ) { m ->
            Image(
                painter = painterResource(m.drawable),
                contentDescription = "Brain mascot feeling ${m.label.lowercase()}",
                modifier = Modifier
                    .size(size * 0.82f)
                    .graphicsLayer {
                        val phase = motion.bob.value
                        translationY = (phase - 0.5f) * 10f * density
                        val s = 0.97f + phase * 0.05f
                        scaleX = s
                        scaleY = s
                        val wobble = motion.wobble.value
                        rotationZ = when (m) {
                            BrainMood.DIZZY -> wobble * 9f
                            BrainMood.WORRIED -> wobble * 3f
                            else -> 0f
                        }
                    },
            )
        }
    }
}

/** How long the mascot stays animated after its page shows or its mood changes. */
private const val MASCOT_AWAKE_MS = 10_000L

private class IdleMotion(val bob: Animatable<Float, AnimationVector1D>, val wobble: Animatable<Float, AnimationVector1D>)

/**
 * The idle loops while [active], then an eased settle to rest (no jump when it stops). Only the
 * moods that sway run the wobble loop at all.
 */
@Composable
private fun rememberIdleMotion(mood: BrainMood, enabled: Boolean, tracker: MotionTracker): IdleMotion {
    val motion = remember { IdleMotion(Animatable(0.5f), Animatable(0f)) }
    LaunchedEffect(enabled, mood) {
        // While it moves, live blur is paused (see MotionTracker); it resumes once it rests.
        suspend fun tracked(block: suspend () -> Unit) {
            tracker.animationStarted()
            try {
                block()
            } finally {
                tracker.animationStopped()
            }
        }
        if (!enabled) {
            tracked { settle(motion) }
            return@LaunchedEffect
        }
        // Rests while anything scrolls, bobs again once it stops (read as snapshot state here).
        snapshotFlow { tracker.scrolling }.distinctUntilChanged().collectLatest { scrolling ->
            tracked { if (scrolling) settle(motion) else idleLoops(motion, mood) }
        }
    }
    return motion
}

private suspend fun settle(motion: IdleMotion) = coroutineScope {
    if (motion.bob.value == 0.5f && motion.wobble.value == 0f) return@coroutineScope
    launch { motion.wobble.animateTo(0f, tween(400, easing = FastOutSlowInEasing)) }
    motion.bob.animateTo(0.5f, tween(700, easing = FastOutSlowInEasing))
}

private suspend fun idleLoops(motion: IdleMotion, mood: BrainMood): Unit = coroutineScope {
        if (mood == BrainMood.DIZZY || mood == BrainMood.WORRIED) {
            val half = if (mood == BrainMood.DIZZY) 420 else 1400
            launch {
                while (true) {
                    motion.wobble.animateTo(1f, tween(half, easing = FastOutSlowInEasing))
                    motion.wobble.animateTo(-1f, tween(half, easing = FastOutSlowInEasing))
                }
            }
        } else {
            launch { motion.wobble.animateTo(0f, tween(400)) }
        }
        while (true) {
            motion.bob.animateTo(1f, tween(1800, easing = FastOutSlowInEasing))
            motion.bob.animateTo(0f, tween(1800, easing = FastOutSlowInEasing))
        }
}

/** Circular progress ring with a gradient arc that springs to new values. */
@Composable
fun ProgressRing(
    fraction: Float,
    color: Color,
    modifier: Modifier = Modifier,
    size: Dp = 220.dp,
    stroke: Dp = 18.dp,
    content: @Composable BoxScope.() -> Unit,
) {
    val track = MindColors.Track
    val gold = MindColors.Gold
    val animated = animateFloatAsState(fraction.coerceIn(0f, 1f), MindMotion.calm(0.001f), label = "ring")
    Box(modifier.size(size), contentAlignment = Alignment.Center) {
        // Brush, stroke and geometry are built once per size/colour change; while the ring springs
        // only the sweep angle changes, read in the draw phase (no allocation, no recomposition).
        Spacer(
            Modifier.size(size).drawWithCache {
                val strokePx = stroke.toPx()
                val inset = strokePx / 2
                val topLeft = Offset(inset, inset)
                val arcSize = Size(this.size.width - strokePx, this.size.height - strokePx)
                val style = Stroke(strokePx, cap = StrokeCap.Round)
                val brush = Brush.sweepGradient(listOf(gold, color, color, gold))
                onDrawBehind {
                    drawArc(track, -90f, 360f, false, topLeft, arcSize, style = style)
                    val sweep = animated.value.coerceIn(0f, 1f)
                    if (sweep > 0f) drawArc(brush, -90f, 360f * sweep, false, topLeft, arcSize, style = style)
                }
            },
        )
        content()
    }
}

@Composable
fun StreakBadge(days: Int, modifier: Modifier = Modifier) {
    val p = MindColors
    Row(
        modifier
            .clip(RoundedCornerShape(50))
            .background(remember(p.AccentContainer) { Brush.horizontalGradient(listOf(p.AccentContainer, p.AccentContainer.copy(alpha = 0.55f))) })
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("🔥", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.width(6.dp))
        Text(
            if (days == 1) "1-day streak" else "$days-day streak",
            style = MaterialTheme.typography.titleSmall,
            color = p.OnAccentContainer,
            fontWeight = FontWeight.Bold,
        )
    }
}

@Composable
fun mindSwitchColors(): SwitchColors = SwitchDefaults.colors(
    checkedThumbColor = MindColors.OnAmber,
    checkedTrackColor = MindColors.Amber,
    checkedBorderColor = MindColors.Amber,
    uncheckedThumbColor = MindColors.TextSecondary,
    uncheckedTrackColor = MindColors.Track,
    uncheckedBorderColor = MindColors.OutlineStrong,
)

@Composable
fun ToggleRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    tint: Color = MindColors.Accent,
) {
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.size(42.dp).clip(RoundedCornerShape(14.dp)).background(tint.copy(alpha = 0.14f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, tint = tint)
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = MindColors.TextPrimary)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MindColors.TextSecondary)
        }
        Spacer(Modifier.width(8.dp))
        Switch(checked = checked, onCheckedChange = onCheckedChange, colors = mindSwitchColors())
    }
}

@Composable
fun Stepper(label: String, value: Int, range: IntRange, onChange: (Int) -> Unit, suffix: String = "") {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MindColors.TextSecondary, modifier = Modifier.width(64.dp))
        IconButton(onClick = { onChange((value - 1).coerceIn(range)) }, enabled = value > range.first) {
            Icon(Icons.Rounded.Remove, contentDescription = "Decrease $label")
        }
        Text(
            "$value$suffix",
            style = MaterialTheme.typography.titleMedium,
            color = MindColors.Accent,
            textAlign = TextAlign.Center,
            modifier = Modifier.width(56.dp),
        )
        IconButton(onClick = { onChange((value + 1).coerceIn(range)) }, enabled = value < range.last) {
            Icon(Icons.Rounded.Add, contentDescription = "Increase $label")
        }
    }
}

/** Vertical bar chart; each bar springs to its new height when data or the period changes. */
@Composable
fun BarChart(
    values: List<Int>,
    modifier: Modifier = Modifier,
    highlight: Int = -1,
    barColor: Color = MindColors.Amber,
    height: Dp = 140.dp,
) {
    val track = MindColors.Track
    val gold = MindColors.Gold
    val max = (values.maxOrNull() ?: 0).coerceAtLeast(1)
    key(values.size) {
        val heights = values.map { v -> animateFloatAsState(v.toFloat() / max, MindMotion.calm(0.001f), label = "bar") }
        // Geometry and the two gradient brushes are built once per size and colour (drawWithCache);
        // while the bars spring, each frame only reads their heights: no allocation per bar per frame.
        Spacer(
            modifier.fillMaxWidth().height(height).drawWithCache {
                val n = heights.size.coerceAtLeast(1)
                val slot = size.width / n
                val barW = (slot * 0.62f).coerceAtLeast(2f)
                val radius = CornerRadius(barW / 2, barW / 2)
                val trackSize = Size(barW, size.height)
                val fill = Brush.verticalGradient(listOf(barColor, barColor.copy(alpha = 0.55f)), startY = 0f, endY = size.height)
                val fillHighlight = Brush.verticalGradient(listOf(gold, barColor.copy(alpha = 0.55f)), startY = 0f, endY = size.height)
                val xs = FloatArray(n) { i -> i * slot + (slot - barW) / 2 }
                onDrawBehind {
                    heights.forEachIndexed { i, state ->
                        val x = xs[i]
                        drawRoundRect(color = track, topLeft = Offset(x, 0f), size = trackSize, cornerRadius = radius)
                        val h = state.value.coerceIn(0f, 1f) * size.height
                        if (h > 0.5f) {
                            drawRoundRect(
                                brush = if (i == highlight) fillHighlight else fill,
                                topLeft = Offset(x, size.height - h),
                                size = Size(barW, h),
                                cornerRadius = radius,
                            )
                        }
                    }
                }
            },
        )
    }
}

@Composable
fun AxisLabels(labels: List<String>, modifier: Modifier = Modifier, spread: Boolean = true) {
    Row(
        modifier.fillMaxWidth().padding(top = 6.dp),
        horizontalArrangement = if (spread) Arrangement.SpaceBetween else Arrangement.SpaceEvenly,
    ) {
        labels.forEach {
            Text(
                it,
                style = MaterialTheme.typography.labelSmall,
                color = MindColors.TextMuted,
                textAlign = TextAlign.Center,
                modifier = if (spread) Modifier else Modifier.weight(1f),
            )
        }
    }
}

@Composable
fun DayCircle(letter: String, fill: Color?, border: Color, textColor: Color, modifier: Modifier = Modifier) {
    Box(
        modifier
            .size(36.dp)
            .clip(CircleShape)
            .background(fill ?: Color.Transparent),
        contentAlignment = Alignment.Center,
    ) {
        Spacer(
            Modifier.size(36.dp).drawWithCache {
                val ring = Stroke(1.5.dp.toPx())
                val radius = size.minDimension / 2 - 1.5.dp.toPx()
                onDrawBehind { drawCircle(border, radius = radius, style = ring) }
            },
        )
        Text(letter, style = MaterialTheme.typography.labelLarge, color = textColor, fontWeight = FontWeight.Bold)
    }
}
