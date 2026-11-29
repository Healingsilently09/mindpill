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
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.foundation.interaction.collectIsDraggedAsState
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
import dev.chrisbanes.haze.HazeState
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
    // This screen's own blur state: its list is the only content source, and only while the screen
    // is actually on display (hidden or covered screens feed no blur at all).
    val haze = LocalScreenHaze.current ?: remember { HazeState() }
    val visible = LocalPageVisible.current
    val backdrop = LocalBackdropHaze.current
    DisposableEffect(haze, visible, backdrop) {
        if (visible) backdrop.state = haze
        onDispose { if (backdrop.state === haze) backdrop.state = null }
    }
    TrackFling(state)
    Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal))) {
        LazyColumn(
            state = state,
            modifier = Modifier.fillMaxSize().glassSource(haze.takeIf { visible }, GlassLayer.CONTENT),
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
        CompositionLocalProvider(LocalScreenHaze provides haze) {
            GlassTopBar(title, subtitle, onBack, onSettings, Modifier.align(Alignment.TopCenter), edgeAlpha = { edge })
        }
    }
}

/**
 * Tells the [FlingTracker] while this list flings: moving with no finger on it. Dragging keeps
 * the blur (slow, and you're looking at it); only the fast, hands-off part pauses it. Collected
 * in a coroutine, so starting or stopping a fling never recomposes the screen.
 */
@Composable
private fun TrackFling(state: LazyListState) {
    val tracker = LocalFlingTracker.current
    val dragged = state.interactionSource.collectIsDraggedAsState()
    LaunchedEffect(state, tracker) {
        var on = false
        try {
            snapshotFlow { state.isScrollInProgress && !dragged.value }.collect { flinging ->
                if (flinging != on) {
                    on = flinging
                    if (flinging) tracker.started() else tracker.stopped()
                }
            }
        } finally {
            if (on) tracker.stopped()
        }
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
    val edge = EdgeStyle.of(p, LocalGlassLevel.current)
    Column(modifier.fillMaxWidth()) {
        Box {
            Box(Modifier.matchParentSize().graphicsLayer { alpha = edgeAlpha() }.scrollEdgeGlass(edge))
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
        }
        // Soft scroll edge: a plain gradient scrim instead of a masked blur (no extra offscreen pass).
        Box(
            Modifier
                .fillMaxWidth()
                .height(TopBarFeather)
                .graphicsLayer { alpha = edgeAlpha() }
                .background(edge.feather),
        )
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

/**
 * Live blur of what scrolls under the bar: unmasked, a third of the input pixels. Falls back to
 * a frosted tint when blur is unavailable or paused for a slide.
 */
@Composable
private fun Modifier.scrollEdgeGlass(edge: EdgeStyle): Modifier {
    val haze = LocalScreenHaze.current
    return if (haze != null && LocalGlassBlur.current.enabled) {
        val gate = LocalBlurGate.current
        this.hazeEffect(state = haze, style = edge.style) {
            inputScale = HazeInputScale.Fixed(LIVE_INPUT_SCALE)
            // Paused (slide or fling): the same node draws the frosted fallback tint, no re-blur.
            blurEnabled = !gate.paused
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
        fallbackTint = HazeTint(p.Background.copy(alpha = 0.92f)),
    )
    /** Bar body without live blur (older devices, or mid-slide). */
    val fallback: Brush = Brush.verticalGradient(
        0f to p.Background.copy(alpha = 0.94f),
        1f to p.Background.copy(alpha = 0.86f),
    )
    /** Fades the bar into the content below it. */
    val feather: Brush = Brush.verticalGradient(
        0f to p.Background.copy(alpha = 0.55f),
        1f to p.Background.copy(alpha = 0f),
    )

    companion object {
        private val cache = HashMap<Pair<MindPalette, Float>, EdgeStyle>(8)
        fun of(p: MindPalette, level: Float): EdgeStyle = cache.getOrPut(p to level) { EdgeStyle(p, level) }
    }
}
