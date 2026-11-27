package com.mindpill.app.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.mindpill.app.domain.MINUTES_PER_DAY
import com.mindpill.app.domain.SegmentKind
import com.mindpill.app.domain.TimelineSegment
import com.mindpill.app.ui.theme.MindColors
import com.mindpill.app.ui.theme.MindMotion
import kotlin.math.roundToInt

/** The 24h "Your day" bar with locked segments and a "Now" marker that glides with a spring. */
@Composable
fun DayTimelineBar(segments: List<TimelineSegment>, nowMinute: Int, modifier: Modifier = Modifier) {
    val p = MindColors
    val now = animateFloatAsState(nowMinute / MINUTES_PER_DAY.toFloat(), MindMotion.standard(0.0005f), label = "now")
    Column(modifier.fillMaxWidth()) {
        BoxWithConstraints(Modifier.fillMaxWidth().height(22.dp)) {
            val labelWidth = 40.dp
            val maxPx = constraints.maxWidth
            val labelPx = with(androidx.compose.ui.platform.LocalDensity.current) { labelWidth.roundToPx() }
            Box(
                Modifier
                    .offset { IntOffset((maxPx * now.value - labelPx / 2f).roundToInt().coerceIn(0, (maxPx - labelPx).coerceAtLeast(0)), 0) }
                    .clip(RoundedCornerShape(6.dp))
                    .background(p.Amber)
                    .padding(horizontal = 6.dp, vertical = 1.dp),
            ) {
                Text("Now", style = MaterialTheme.typography.labelSmall, color = p.OnAmber, fontWeight = FontWeight.Bold)
            }
        }
        Canvas(Modifier.fillMaxWidth().height(30.dp).padding(top = 4.dp)) {
            val h = size.height
            drawRoundRect(p.Good.copy(alpha = 0.22f), size = size, cornerRadius = CornerRadius(h / 2, h / 2))
            segments.forEach { s ->
                val x0 = size.width * s.startMinute / MINUTES_PER_DAY
                val x1 = size.width * s.endMinute / MINUTES_PER_DAY
                val color = if (s.kind == SegmentKind.NIGHT) p.Night else p.Amber
                drawRoundRect(color.copy(alpha = 0.85f), topLeft = Offset(x0, 0f), size = Size((x1 - x0).coerceAtLeast(2f), h), cornerRadius = CornerRadius(8f, 8f))
            }
            val nx = size.width * now.value
            drawLine(p.Gold, Offset(nx, -6.dp.toPx()), Offset(nx, h + 2.dp.toPx()), strokeWidth = 3.dp.toPx())
            drawCircle(p.Gold, radius = 4.dp.toPx(), center = Offset(nx, h + 2.dp.toPx()))
        }
        AxisLabels(listOf("12a", "6a", "12p", "6p", "12a"))
    }
}
