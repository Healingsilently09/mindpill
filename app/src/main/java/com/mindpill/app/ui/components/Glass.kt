package com.mindpill.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mindpill.app.ui.theme.MindColors
import com.mindpill.app.ui.theme.MindPalette

/**
 * Frosted glass surface: a translucent tinted body, a soft sheen from the top, and a gradient rim
 * that catches light on the top edge. Pure gradients, no per-frame blur, so it stays cheap on
 * every device tier while reading as glass over the ambient [GlassBackground].
 *
 * [strong] uses a denser body for surfaces that float over scrolling content (navigation bar,
 * dialogs), where legibility matters more than see-through.
 */
fun Modifier.glass(palette: MindPalette, shape: Shape, strong: Boolean = false, rim: Dp = 1.dp): Modifier {
    val body = if (strong) {
        Brush.verticalGradient(listOf(palette.GlassStrong, palette.GlassStrong))
    } else {
        Brush.verticalGradient(listOf(palette.GlassTop, palette.GlassBottom))
    }
    val sheen = Brush.verticalGradient(0f to palette.GlassSheen, 0.45f to Color.Transparent)
    val edge = Brush.verticalGradient(listOf(palette.GlassRimTop, palette.GlassRimBottom))
    return this
        .clip(shape)
        .background(body, shape)
        .background(sheen, shape)
        .border(rim, edge, shape)
}

/** Composable-scope shorthand for [glass] with the current palette. */
@Composable
fun Modifier.glass(shape: Shape, strong: Boolean = false): Modifier = glass(MindColors, shape, strong)

/**
 * App-wide backdrop: the base colour with three large, soft colour orbs. Drawn once per size or
 * palette change (cached), never per frame, so it costs nothing while scrolling or animating.
 */
@Composable
fun GlassBackground(modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    val p = MindColors
    Box(
        modifier
            .fillMaxSize()
            .drawWithCache {
                val w = size.width
                val h = size.height
                fun orb(color: Color, x: Float, y: Float, r: Float) =
                    Brush.radialGradient(listOf(color, color.copy(alpha = 0f)), center = Offset(x, y), radius = r)
                val amber = orb(p.OrbAmber, w * 0.12f, h * 0.06f, w * 0.85f)
                val rose = orb(p.OrbRose, w * 1.05f, h * 0.42f, w * 0.75f)
                val violet = orb(p.OrbViolet, w * 0.15f, h * 0.98f, w * 0.9f)
                onDrawBehind {
                    drawRect(p.Background)
                    drawRect(amber)
                    drawRect(rose)
                    drawRect(violet)
                }
            },
        content = content,
    )
}
