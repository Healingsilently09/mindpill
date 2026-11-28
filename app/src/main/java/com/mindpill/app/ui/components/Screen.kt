@file:OptIn(ExperimentalHazeApi::class)

package com.mindpill.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.graphicsLayer
import com.mindpill.app.ui.theme.MindMotion
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mindpill.app.ui.theme.MindColors
import com.mindpill.app.ui.theme.MindPalette
import dev.chrisbanes.haze.ExperimentalHazeApi
import dev.chrisbanes.haze.HazeInputScale
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeEffect

/** Height reserved at the bottom of every screen for floating chrome (the tab bar), above the nav bar. */
val LocalBottomChrome = compositionLocalOf { 0.dp }

/** Height of the title row inside the top bar (below the status bar and any cutout). */
val TopBarHeight = 56.dp

/** The extra soft "scroll edge" under the top bar where the blur feathers out. */
private val TopBarFeather = 22.dp

/** Gap between list items: compact, like iOS grouped lists. */
val ListGap = 12.dp

/**
 * A full screen: a lazily composed list (only visible rows are built, so opening is instant) under a
 * floating Liquid Glass top bar. The bar starts below the status bar and display cutout, so titles
 * never collide with the clock, notch or status icons, and it live-blurs the list scrolling behind
 * it with a feathered bottom edge. The list scrolls under the bottom tab bar too.
 */
@Composable
fun MindScreen(
    title: String,
    subtitle: String? = null,
    onBack: (() -> Unit)? = null,
    onSettings: (() -> Unit)? = null,
    state: LazyListState = rememberLazyListState(),
    horizontalPadding: Dp = 16.dp,
    content: LazyListScope.() -> Unit,
) {
    val top = WindowInsets.statusBars.union(WindowInsets.displayCutout).only(WindowInsetsSides.Top)
        .asPaddingValues().calculateTopPadding()
    val bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + LocalBottomChrome.current
    Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal))) {
        LazyColumn(
            state = state,
            modifier = Modifier.fillMaxSize().glassSource(GlassLayer.CONTENT),
            contentPadding = PaddingValues(
                start = horizontalPadding,
                end = horizontalPadding,
                top = top + TopBarHeight + 4.dp,
                bottom = bottom + 20.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(ListGap),
            content = content,
        )
        // Like iOS 26: the scroll-edge blur only appears once content actually passes under the bar.
        val scrolled by remember(state) {
            derivedStateOf { state.firstVisibleItemIndex > 0 || state.firstVisibleItemScrollOffset > 0 }
        }
        val edge by animateFloatAsState(if (scrolled) 1f else 0f, MindMotion.quick(0.01f), label = "edge")
        GlassTopBar(title, subtitle, onBack, onSettings, Modifier.align(Alignment.TopCenter), edgeAlpha = { edge })
    }
}

/**
 * iOS 26-style top bar: the status-bar zone and title row are a live, lightly tinted blur of the
 * content beneath, masked so the blur fades out over a short feather instead of ending in a hard
 * line. Buttons are small glass circles; the title is compact (21 sp).
 */
@Composable
fun GlassTopBar(
    title: String,
    subtitle: String?,
    onBack: (() -> Unit)?,
    onSettings: (() -> Unit)?,
    modifier: Modifier = Modifier,
    edgeAlpha: () -> Float = { 1f },
) {
    val p = MindColors
    Box(modifier.fillMaxWidth()) {
        Box(Modifier.matchParentSize().graphicsLayer { alpha = edgeAlpha() }.scrollEdgeGlass(p))
        Column {
            Row(
                Modifier
                    .windowInsetsPadding(WindowInsets.statusBars.union(WindowInsets.displayCutout).only(WindowInsetsSides.Top))
                    .fillMaxWidth()
                    .height(TopBarHeight)
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (onBack != null) {
                    GlassIconButton(Icons.AutoMirrored.Rounded.ArrowBack, "Back", onBack)
                    Spacer(Modifier.width(10.dp))
                } else {
                    Spacer(Modifier.width(4.dp))
                }
                Column(Modifier.weight(1f)) {
                    Text(
                        title,
                        style = ScreenTitleStyle,
                        color = p.TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (subtitle != null) {
                        Text(
                            subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = p.TextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (onSettings != null) {
                    Spacer(Modifier.width(10.dp))
                    GlassIconButton(Icons.Rounded.Settings, "Settings", onSettings, tint = p.Accent)
                }
            }
            Spacer(Modifier.height(TopBarFeather))
        }
    }
}

private val ScreenTitleStyle = androidx.compose.ui.text.TextStyle(
    fontSize = 21.sp,
    lineHeight = 26.sp,
    fontWeight = FontWeight.Bold,
    letterSpacing = 0.1.sp,
)

/** A 40 dp frosted circle button (back, settings). */
@Composable
fun GlassIconButton(icon: ImageVector, description: String, onClick: () -> Unit, tint: Color = MindColors.TextPrimary) {
    val interaction = remember { MutableInteractionSource() }
    IconButton(
        onClick = onClick,
        interactionSource = interaction,
        modifier = Modifier.size(40.dp).fluidPress(interaction).glass(CircleShape),
    ) {
        Icon(icon, contentDescription = description, tint = tint, modifier = Modifier.size(20.dp))
    }
}

/** Live blur of what scrolls under the bar, fading out at the bottom (scroll-edge effect). */
@Composable
private fun Modifier.scrollEdgeGlass(p: MindPalette): Modifier {
    val blur = LocalGlassBlur.current
    val edge = EdgeStyle.of(p, LocalGlassLevel.current)
    return if (blur.active) {
        this.hazeEffect(state = blur.state!!, style = edge.style) {
            inputScale = HazeInputScale.Fixed(0.4f)
            mask = edge.mask
        }
    } else {
        this.background(edge.fallback)
    }
}

private class EdgeStyle(p: MindPalette, level: Float) {
    val style = HazeStyle(
        backgroundColor = p.Background,
        tint = HazeTint(p.BlurTint.scaledAlpha(GlassTuning.opacityScale(level))),
        blurRadius = 24.dp * GlassTuning.blurScale(level),
        noiseFactor = 0f,
    )
    val mask: Brush = Brush.verticalGradient(0f to Color.Black, 0.72f to Color.Black, 1f to Color.Transparent)
    val fallback: Brush = Brush.verticalGradient(
        0f to p.Background.copy(alpha = 0.94f),
        0.7f to p.Background.copy(alpha = 0.82f),
        1f to p.Background.copy(alpha = 0f),
    )

    companion object {
        private val cache = HashMap<Pair<MindPalette, Float>, EdgeStyle>(8)
        fun of(p: MindPalette, level: Float): EdgeStyle = cache.getOrPut(p to level) { EdgeStyle(p, level) }
    }
}
