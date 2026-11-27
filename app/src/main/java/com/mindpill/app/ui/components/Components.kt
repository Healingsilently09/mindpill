package com.mindpill.app.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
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
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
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

@get:DrawableRes
val BrainMood.drawable: Int
    get() = when (this) {
        BrainMood.HAPPY -> R.drawable.brain_happy
        BrainMood.FOCUSED -> R.drawable.brain_focused
        BrainMood.WORRIED -> R.drawable.brain_worried
        BrainMood.DIZZY -> R.drawable.brain_dizzy
    }

@Composable
fun MindCard(
    modifier: Modifier = Modifier,
    contentPadding: Dp = 20.dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        color = MindColors.Card,
        border = BorderStroke(1.dp, MindColors.Outline.copy(alpha = 0.6f)),
    ) {
        Column(Modifier.padding(contentPadding), content = content)
    }
}

@Composable
fun ScreenHeader(title: String, subtitle: String? = null, onSettings: (() -> Unit)? = null) {
    Row(
        Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.headlineMedium, color = MindColors.TextPrimary)
            if (subtitle != null) {
                Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MindColors.TextSecondary)
            }
        }
        if (onSettings != null) {
            FilledTonalIconButton(onClick = onSettings) {
                Icon(Icons.Rounded.Settings, contentDescription = "Settings")
            }
        }
    }
}

@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text.uppercase(),
        style = MaterialTheme.typography.labelSmall,
        color = MindColors.Amber,
        modifier = modifier.padding(bottom = 8.dp),
    )
}

/** Animated Brain Mascot: bobs gently, sways when worried, wobbles when dizzy. */
@Composable
fun BrainMascot(mood: BrainMood, modifier: Modifier = Modifier, size: Dp = 140.dp, animate: Boolean = true) {
    val transition = rememberInfiniteTransition(label = "brain")
    val bob by transition.animateFloat(
        initialValue = 0f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1800, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "bob",
    )
    val wobble by transition.animateFloat(
        initialValue = -1f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(if (mood == BrainMood.DIZZY) 420 else 1400, easing = LinearEasing), RepeatMode.Reverse),
        label = "wobble",
    )
    val phase = if (animate) bob else 0.5f
    val tilt = when {
        !animate -> 0f
        mood == BrainMood.DIZZY -> wobble * 9f
        mood == BrainMood.WORRIED -> wobble * 3f
        else -> 0f
    }
    Box(modifier.size(size), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(size)) {
            drawCircle(
                brush = Brush.radialGradient(listOf(MindColors.Amber.copy(alpha = 0.22f), Color.Transparent)),
                radius = this.size.minDimension / 2,
            )
        }
        Crossfade(targetState = mood, label = "mood") { m ->
            Image(
                painter = painterResource(m.drawable),
                contentDescription = "Brain mascot feeling ${m.label.lowercase()}",
                modifier = Modifier
                    .size(size * 0.82f)
                    .graphicsLayer {
                        translationY = (phase - 0.5f) * 10f * density
                        val s = 0.97f + phase * 0.05f
                        scaleX = s
                        scaleY = s
                    }
                    .rotate(tilt),
            )
        }
    }
}

/** Circular progress ring with a gradient arc. */
@Composable
fun ProgressRing(
    fraction: Float,
    color: Color,
    modifier: Modifier = Modifier,
    size: Dp = 220.dp,
    stroke: Dp = 18.dp,
    content: @Composable BoxScope.() -> Unit,
) {
    val animated by animateFloatAsState(fraction.coerceIn(0f, 1f), tween(900, easing = FastOutSlowInEasing), label = "ring")
    Box(modifier.size(size), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(size)) {
            val strokePx = stroke.toPx()
            val inset = strokePx / 2
            val arcSize = Size(this.size.width - strokePx, this.size.height - strokePx)
            drawArc(MindColors.Track, -90f, 360f, false, Offset(inset, inset), arcSize, style = Stroke(strokePx, cap = StrokeCap.Round))
            if (animated > 0f) {
                drawArc(
                    brush = Brush.sweepGradient(listOf(MindColors.Gold, color, color, MindColors.Gold)),
                    startAngle = -90f,
                    sweepAngle = 360f * animated,
                    useCenter = false,
                    topLeft = Offset(inset, inset),
                    size = arcSize,
                    style = Stroke(strokePx, cap = StrokeCap.Round),
                )
            }
        }
        content()
    }
}

@Composable
fun StreakBadge(days: Int, modifier: Modifier = Modifier) {
    Row(
        modifier
            .clip(RoundedCornerShape(50))
            .background(Brush.horizontalGradient(listOf(Color(0xFF3A2A12), Color(0xFF2A2117))))
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("🔥", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.width(6.dp))
        Text(
            if (days == 1) "1-day streak" else "$days-day streak",
            style = MaterialTheme.typography.titleSmall,
            color = MindColors.Gold,
            fontWeight = FontWeight.Bold,
        )
    }
}

@Composable
fun mindSwitchColors() = SwitchDefaults.colors(
    checkedThumbColor = MindColors.OnAmber,
    checkedTrackColor = MindColors.Amber,
    uncheckedThumbColor = MindColors.TextSecondary,
    uncheckedTrackColor = MindColors.Track,
    uncheckedBorderColor = MindColors.Outline,
)

@Composable
fun ToggleRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    tint: Color = MindColors.Amber,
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
            color = MindColors.Gold,
            textAlign = TextAlign.Center,
            modifier = Modifier.width(56.dp),
        )
        IconButton(onClick = { onChange((value + 1).coerceIn(range)) }, enabled = value < range.last) {
            Icon(Icons.Rounded.Add, contentDescription = "Increase $label")
        }
    }
}

/** Vertical bar chart drawn on a Canvas. */
@Composable
fun BarChart(
    values: List<Int>,
    modifier: Modifier = Modifier,
    highlight: Int = -1,
    barColor: Color = MindColors.Amber,
    height: Dp = 140.dp,
) {
    val max = (values.maxOrNull() ?: 0).coerceAtLeast(1)
    Canvas(modifier.fillMaxWidth().height(height)) {
        val n = values.size.coerceAtLeast(1)
        val slot = size.width / n
        val barW = (slot * 0.62f).coerceAtLeast(2f)
        val radius = barW / 2
        values.forEachIndexed { i, v ->
            val x = i * slot + (slot - barW) / 2
            drawRoundRect(
                color = MindColors.Track,
                topLeft = Offset(x, 0f),
                size = Size(barW, size.height),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(radius, radius),
                alpha = 0.45f,
            )
            if (v > 0) {
                val h = (v.toFloat() / max) * size.height
                drawRoundRect(
                    brush = Brush.verticalGradient(
                        listOf(if (i == highlight) MindColors.Gold else barColor, barColor.copy(alpha = 0.55f)),
                        startY = size.height - h, endY = size.height,
                    ),
                    topLeft = Offset(x, size.height - h),
                    size = Size(barW, h),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(radius, radius),
                )
            }
        }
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
            .background(fill ?: Color.Transparent)
            .then(Modifier),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(36.dp)) {
            drawCircle(border, radius = size.minDimension / 2 - 1.5.dp.toPx(), style = Stroke(1.5.dp.toPx()))
        }
        Text(letter, style = MaterialTheme.typography.labelLarge, color = textColor, fontWeight = FontWeight.Bold)
    }
}
