package com.mindpill.app.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mindpill.app.ui.components.fluidPress
import com.mindpill.app.ui.components.LocalMotionTracker
import com.mindpill.app.ui.components.glass
import com.mindpill.app.ui.theme.MindColors
import com.mindpill.app.ui.theme.MindMotion
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sign

/** One entry of the tab bar. */
@Immutable
data class NavTab(val label: String, val icon: ImageVector)

/** Height of the floating tab bar itself (screens keep this much clear above it). */
val BottomNavBarHeight = 60.dp

private val PillWidth = 40.dp
private val PillHeight = 26.dp
private val BarPadding = 4.dp

/**
 * Moves the pager to [page] with a single one-page slide, however far away the page is (a long
 * jump would otherwise race through every tab in between).
 */
suspend fun PagerState.glideTo(page: Int) {
    if (page == currentPage && currentPageOffsetFraction == 0f) return
    val distance = page - currentPage
    if (abs(distance) > 1) scrollToPage(page - distance.sign)
    animateScrollToPage(page, animationSpec = MindMotion.screen())
}

/**
 * The floating Liquid Glass tab bar, wired straight to the pager:
 *  - the sage selection pill tracks the pager's live position while you swipe the content
 *    (read in the draw phase, so a swipe never recomposes the bar);
 *  - tap a tab to glide there;
 *  - drag along the bar to scrub between tabs, and let go to settle on the nearest.
 */
@Composable
fun BottomNavBar(items: List<NavTab>, pager: PagerState, onSelect: (Int) -> Unit, modifier: Modifier = Modifier) {
    val scope = rememberCoroutineScope()
    // Scrubbing moves the pager by raw deltas (not a scroll the pager reports), so it tells the
    // blur gate itself: live blur never runs under a finger drag.
    val motion = LocalMotionTracker.current
    BoxWithConstraints(
        modifier
            .navigationBarsPadding()
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .fillMaxWidth()
            .height(BottomNavBarHeight)
            .glass(RoundedCornerShape(BottomNavBarHeight / 2), strong = true, elevation = 10.dp, live = true)
            .padding(horizontal = BarPadding)
            .pointerInput(pager, items.size, motion) {
                var dragging = false
                fun stopped() {
                    if (dragging) {
                        dragging = false
                        motion.scrollStopped()
                    }
                }
                detectHorizontalDragGestures(
                    onDragStart = {
                        if (!dragging) {
                            dragging = true
                            motion.scrollStarted()
                        }
                    },
                    onDragEnd = {
                        stopped()
                        val target = (pager.currentPage + pager.currentPageOffsetFraction).roundToInt().coerceIn(0, items.lastIndex)
                        scope.launch { pager.animateScrollToPage(target, animationSpec = MindMotion.screen()) }
                    },
                    onDragCancel = {
                        stopped()
                        scope.launch { pager.animateScrollToPage(pager.currentPage) }
                    },
                ) { change, dx ->
                    change.consume()
                    // One tab-width along the bar = one page of content.
                    val itemWidth = size.width.toFloat() / items.size
                    val pageWidth = pager.layoutInfo.pageSize + pager.layoutInfo.pageSpacing
                    pager.dispatchRawDelta(dx * pageWidth / itemWidth)
                }
            },
    ) {
        val itemWidth = maxWidth / items.size
        // The single sliding pill, behind the icons.
        Box(
            Modifier
                .offset(y = 10.5.dp)
                .size(PillWidth, PillHeight)
                .graphicsLayer {
                    val position = pager.currentPage + pager.currentPageOffsetFraction
                    translationX = (position * itemWidth.toPx()) + (itemWidth.toPx() - PillWidth.toPx()) / 2
                }
                .clip(RoundedCornerShape(PillHeight / 2))
                .background(MindColors.Amber),
        )
        Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
            items.forEachIndexed { i, item ->
                NavItem(item, pager, i, Modifier.weight(1f)) { onSelect(i) }
            }
        }
    }
}

@Composable
private fun NavItem(item: NavTab, pager: PagerState, index: Int, modifier: Modifier, onClick: () -> Unit) {
    // Derived per item: a page change recomposes only the two items that flip, not the whole bar.
    val selected by remember(pager, index) { derivedStateOf { pager.currentPage == index } }
    val p = MindColors
    val t by animateFloatAsState(if (selected) 1f else 0f, MindMotion.quick(0.001f), label = "tab")
    val interaction = remember { MutableInteractionSource() }
    Column(
        modifier
            .fillMaxHeight()
            .fluidPress(interaction)
            .clip(RoundedCornerShape(18.dp))
            .selectable(selected = selected, onClick = onClick, role = Role.Tab, interactionSource = interaction, indication = ripple()),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(Modifier.size(PillWidth, PillHeight), contentAlignment = Alignment.Center) {
            Icon(item.icon, contentDescription = null, tint = lerp(p.TextSecondary, p.OnAmber, t), modifier = Modifier.size(19.dp))
        }
        Text(
            item.label,
            style = NavLabelStyle,
            color = lerp(p.TextSecondary, p.Accent, t),
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Clip,
            modifier = Modifier.padding(top = 1.dp),
        )
    }
}

private val NavLabelStyle = TextStyle(fontSize = 10.sp, lineHeight = 12.sp, letterSpacing = 0.sp)
