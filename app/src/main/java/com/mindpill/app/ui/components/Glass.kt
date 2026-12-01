@file:OptIn(ExperimentalHazeApi::class)

package com.mindpill.app.ui.components

import android.app.ActivityManager
import android.os.Build
import android.view.WindowManager
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.content.ContextCompat
import com.mindpill.app.ui.theme.Brand
import com.mindpill.app.ui.theme.MindColors
import com.mindpill.app.ui.theme.MindMotion
import com.mindpill.app.ui.theme.MindPalette
import dev.chrisbanes.haze.ExperimentalHazeApi
import dev.chrisbanes.haze.HazeInputScale
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeEffect
import dev.chrisbanes.haze.hazeSource
import java.util.IdentityHashMap
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.function.Consumer

/**
 * Whether live blur may run at all. [enabled] follows the same device signal as the floating
 * pill: Android 12+ with cross-window blur available (off on low-RAM devices, in Battery Saver,
 * or when the system disables it).
 */
@Immutable
data class GlassBlur(val enabled: Boolean)

val LocalGlassBlur = staticCompositionLocalOf { GlassBlur(enabled = false) }

/**
 * The blur state of the screen this subtree belongs to. Every screen owns its own small
 * [HazeState] (its list is the only content source), so effects never walk other tabs' layers,
 * and screens that aren't composed cost nothing. Null outside a screen (dialogs, the ring screen).
 */
val LocalScreenHaze = compositionLocalOf<HazeState?> { null }

/**
 * When live blur steps aside: while a page or tab slides, while anything scrolls or is dragged,
 * and while an idle animation runs in the content (see [MotionTracker]). Bars then show
 * their frosted tint, so those frames are pure GPU translation with no re-blur, at any refresh
 * rate (60 to 185 Hz panels alike).
 *
 * [paused] is read inside Haze's effect block, which observes snapshot state on its own: a pause
 * starting or ending flips the effect in place, with no recomposition and no modifier swap (the
 * hitch at the start and end of every swipe that a composition-local flag used to cause).
 * Gates chain: a child gate is paused when its own condition holds or any parent's does.
 */
@Stable
class BlurGate internal constructor(private val parent: BlurGate?, private val condition: () -> Boolean) {
    val paused: Boolean get() = condition() || parent?.paused == true
}

val LocalBlurGate = staticCompositionLocalOf { BlurGate(null) { false } }

/** A gate paused while [paused] (read as snapshot state) holds, or while the enclosing gate is. */
@Composable
fun rememberBlurGate(paused: () -> Boolean): BlurGate {
    val parent = LocalBlurGate.current
    val condition = rememberUpdatedState(paused)
    return remember(parent) { BlurGate(parent) { condition.value() } }
}

/**
 * What is moving on screen right now, for the blur gate. Live blur is fully decoupled from touch:
 * it pauses while any list or the tab bar is being dragged or is flinging ([scrolling]), and
 * while an idle animation such as the Brain mascot's bob runs inside the blurred content (each of
 * its frames would otherwise force every bar above it to re-blur). Counts, so overlapping motions
 * never resume blur early; read as snapshot state, so nothing recomposes when they change.
 */
@Stable
class MotionTracker {
    private var scrolls by mutableIntStateOf(0)
    private var animations by mutableIntStateOf(0)

    /** A list or the tab bar is being dragged or is flinging. */
    val scrolling: Boolean get() = scrolls > 0

    /** Anything that pauses blur: scrolling, or an idle animation in the content. */
    val moving: Boolean get() = scrolls > 0 || animations > 0

    fun scrollStarted() { scrolls++ }
    fun scrollStopped() { if (scrolls > 0) scrolls-- }
    fun animationStarted() { animations++ }
    fun animationStopped() { if (animations > 0) animations-- }
}

val LocalMotionTracker = staticCompositionLocalOf { MotionTracker() }

/**
 * The shared, fixed backdrop is a blur source only for the screen currently on display: that
 * screen registers its [HazeState] here and the backdrop attaches to it (one source, one owner).
 */
@Stable
class BackdropHaze {
    var state: HazeState? by mutableStateOf(null)
}

val LocalBackdropHaze = staticCompositionLocalOf { BackdropHaze() }

/**
 * Blur layers: the ambient backdrop sits below each screen's scrolling list; the floating chrome
 * (top bars, tab bar) sits above both and blurs whatever passes under it.
 */
object GlassLayer {
    const val BACKDROP = 0f
    const val CONTENT = 1f
}

/**
 * True while the surrounding page is on screen. Tabs stay composed while hidden (kept warm), so
 * idle loops such as the mascot's bob read this and stop instead of ticking every frame.
 */
val LocalPageVisible = compositionLocalOf { true }

/**
 * Glass translucency, 0 = clear … 1 = frosted (Settings → Appearance). Quantised to 21 steps so
 * dragging the slider re-renders glass a handful of times, not every frame.
 */
val LocalGlassLevel = compositionLocalOf { 0.5f }

/** Live preview of the translucency slider while dragging; null when showing the saved value. */
object GlassTuning {
    const val STEPS = 20
    private val _live = MutableStateFlow<Float?>(null)
    val live: StateFlow<Float?> = _live.asStateFlow()

    fun quantize(v: Float): Float = (v.coerceIn(0f, 1f) * STEPS).roundToInt() / STEPS.toFloat()

    fun preview(v: Float) {
        _live.value = quantize(v)
    }

    /** Keeps the preview on screen until the saved value arrives, so the glass never flicks back. */
    fun endPreview(committed: Float, saved: Float) {
        if (quantize(committed) == quantize(saved)) _live.value = null
    }

    fun onSaved(saved: Float) {
        if (_live.value == quantize(saved)) _live.value = null
    }

    fun describe(v: Float): String = when {
        v < 0.2f -> "Clear"
        v < 0.42f -> "Light"
        v < 0.6f -> "Balanced"
        v < 0.8f -> "Soft"
        else -> "Frosted"
    }

    /** Body/tint opacity multiplier: 0.35× (clear) … 1× (default) … 1.8× (frosted). */
    fun opacityScale(level: Float): Float = if (level < 0.5f) 0.35f + 1.3f * level else 1f + 1.6f * (level - 0.5f)

    /** Blur radius multiplier: 0.5× … 1.5×. */
    fun blurScale(level: Float): Float = 0.5f + level
}

internal fun Color.scaledAlpha(scale: Float): Color = copy(alpha = (alpha * scale).coerceIn(0f, 0.97f))

private val CardBlur = 22.dp
private val StrongBlur = 30.dp

/** True while the device can render live blur; updates when the system toggles it. */
@Composable
fun rememberBlurAvailable(): Boolean {
    if (!LIVE_BLUR_ENABLED) return false
    val context = LocalContext.current
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return false
    val lowRam = remember { context.getSystemService(ActivityManager::class.java)?.isLowRamDevice == true }
    if (lowRam) return false
    val wm = remember { context.getSystemService(WindowManager::class.java) }
    var enabled by remember { mutableStateOf(wm.isCrossWindowBlurEnabled) }
    DisposableEffect(wm) {
        val listener = Consumer<Boolean> { enabled = it }
        wm.addCrossWindowBlurEnabledListener(ContextCompat.getMainExecutor(context), listener)
        onDispose { wm.removeCrossWindowBlurEnabledListener(listener) }
    }
    return enabled
}

/**
 * Luminous frosted glass (iOS-style material).
 *
 * Layers, back to front: a light, translucent body that lets the backdrop glow through; a bright
 * sheen falling from the top edge; and a specular rim that is brightest along the top. Regular
 * (translucent) glass casts no drop shadow: a shadow would show through the body and muddy it, so
 * depth comes from light, not darkness. [strong] glass (nav bar, dialogs) is dense enough to keep
 * a soft [elevation] shadow.
 *
 * Nothing here animates or re-blurs: brushes are built once per palette and shared by every card,
 * so scrolling lists of cards is pure display-list replay.
 *
 * [live] = true: real-time backdrop blur (Haze, GPU RenderEffect) for chrome that floats over
 * scrolling content (the tab bar). It samples at half resolution with no noise, and falls back to
 * the tint when the device can't blur. Cards stay non-live, so a scrolling list never blurs itself.
 */
@Composable
fun Modifier.glass(
    shape: Shape,
    strong: Boolean = false,
    elevation: Dp = if (strong) 14.dp else 0.dp,
    live: Boolean = false,
): Modifier {
    val p = MindColors
    val brushes = GlassBrushes.of(p, strong, LocalGlassLevel.current)
    val haze = if (live && LocalGlassBlur.current.enabled) LocalScreenHaze.current else null
    return if (haze != null) {
        val gate = LocalBlurGate.current
        // Live: no outline shadow under a blurred, clipped surface (it costs an extra pass per
        // frame while content scrolls beneath); depth comes from the sheen and rim instead.
        // While the gate is paused the same node draws its frosted fallback tint instead.
        this
            .clip(shape)
            .hazeEffect(state = haze, style = brushes.hazeStyle) {
                inputScale = HazeInputScale.Fixed(LIVE_INPUT_SCALE)
                blurEnabled = !gate.paused
            }
            .glassFinish(brushes, shape)
    } else {
        val lifted = if (strong && elevation > 0.dp) {
            this.shadow(elevation, shape, clip = false, ambientColor = p.Shadow, spotColor = p.Shadow)
        } else {
            this
        }
        lifted.clip(shape).glassSurface(brushes, shape)
    }
}

/**
 * The whole glass surface in one cached draw: body, top sheen and rim share one outline built
 * once per size (drawWithCache), instead of three separate modifiers each re-creating the shape's
 * outline. The rim is inset by half its width so the clip never shaves it.
 */
private fun Modifier.glassSurface(brushes: GlassBrushes, shape: Shape, rim: Dp = 1.dp): Modifier = this.drawWithCache {
    val outline = shape.createOutline(size, layoutDirection, this)
    val rimPx = rim.toPx()
    val inset = rimPx / 2f
    val rimOutline = shape.createOutline(Size(size.width - rimPx, size.height - rimPx), layoutDirection, this)
    val rimStroke = Stroke(width = rimPx)
    onDrawBehind {
        drawOutline(outline, brushes.body)
        drawOutline(outline, brushes.sheen)
        translate(inset, inset) { drawOutline(rimOutline, brushes.rim, style = rimStroke) }
    }
}

/** Brushes and blur style for one palette, built once and shared by every glass surface. */
@Immutable
private class GlassBrushes(palette: MindPalette, strong: Boolean, level: Float) {
    private val opacity = GlassTuning.opacityScale(level)
    val body: Brush = if (strong) {
        val c = palette.GlassStrong.scaledAlpha(opacity)
        Brush.verticalGradient(listOf(c, c))
    } else {
        Brush.verticalGradient(listOf(palette.GlassTop.scaledAlpha(opacity), palette.GlassBottom.scaledAlpha(opacity)))
    }
    // Light falling on the glass: bright at the top edge, gone by the middle.
    val sheen: Brush = Brush.verticalGradient(
        0f to palette.GlassSheen,
        0.18f to palette.GlassSheen.copy(alpha = palette.GlassSheen.alpha * 0.45f),
        0.55f to Color.Transparent,
    )
    // Specular rim: a crisp highlight on the top edge fading to a faint line at the bottom. Strong
    // glass (the tab bar, dialogs) wears the brand edge instead: a coral light along its rim.
    val rim: Brush = if (strong) {
        Brush.horizontalGradient(
            0f to Brand.Coral.copy(alpha = if (palette.IsDark) 0.55f else 0.45f),
            0.5f to palette.GlassRimTop.copy(alpha = palette.GlassRimTop.alpha * 0.6f),
            1f to Brand.CoralSoft.copy(alpha = if (palette.IsDark) 0.45f else 0.40f),
        )
    } else {
        Brush.verticalGradient(
            0f to palette.GlassRimTop,
            0.35f to palette.GlassRimTop.copy(alpha = palette.GlassRimTop.alpha * 0.4f),
            1f to palette.GlassRimBottom,
        )
    }
    val hazeStyle = HazeStyle(
        backgroundColor = palette.Background,
        tint = HazeTint((if (strong) palette.BlurTintStrong else palette.BlurTint).scaledAlpha(opacity)),
        blurRadius = (if (strong) StrongBlur else CardBlur) * GlassTuning.blurScale(level),
        noiseFactor = 0f,
        // Drawn while blur is paused (slides, flings): the same body as non-live glass.
        fallbackTint = HazeTint(if (strong) palette.GlassStrong.scaledAlpha(opacity) else palette.GlassTop.scaledAlpha(opacity)),
    )

    companion object {
        private val cache = IdentityHashMap<MindPalette, Array<GlassBrushes?>>(4)

        /** Main-thread only (composition and drawing); palettes are a few shared constants. */
        fun of(palette: MindPalette, strong: Boolean, level: Float = 0.5f): GlassBrushes {
            val slots = cache.getOrPut(palette) { arrayOfNulls(2 * (GlassTuning.STEPS + 1)) }
            val step = (level.coerceIn(0f, 1f) * GlassTuning.STEPS).roundToInt()
            val i = step * 2 + if (strong) 1 else 0
            return slots[i] ?: GlassBrushes(palette, strong, step / GlassTuning.STEPS.toFloat()).also { slots[i] = it }
        }
    }
}

/** Pill-matched glass tint for callers outside composition. */
fun Modifier.glassTint(palette: MindPalette, shape: Shape, strong: Boolean = false): Modifier {
    val brushes = GlassBrushes.of(palette, strong)
    return this.clip(shape).background(brushes.body, shape).glassFinish(brushes, shape)
}

/** Sheen from the top plus a gradient rim: the "light on glass" layer shared by every surface. */
private fun Modifier.glassFinish(brushes: GlassBrushes, shape: Shape, rim: Dp = 1.dp): Modifier =
    this.background(brushes.sheen, shape).border(rim, brushes.rim, shape)

/** Registers this node's content as a blur source of [state] at [layer] (no-op when null/off). */
@Composable
fun Modifier.glassSource(state: HazeState?, layer: Float): Modifier =
    if (state != null && LocalGlassBlur.current.enabled) this.hazeSource(state, zIndex = layer) else this

/**
 * Live (real-time) Haze blur is switched off app-wide. Every glass surface draws its frosted
 * tint instead: the same body, sheen and rim, with no backdrop sampling. Live blur recorded the
 * content into extra graphics layers and re-blurred on GPU, and its per-frame allocations kept
 * the garbage collector busy, which showed as stutter while scrolling on many phones. With this
 * off, no Haze source or effect node is created at all (glass() and glassSource() check it).
 */
const val LIVE_BLUR_ENABLED = false

/** The backdrop's light pools are painted at 1/[BACKDROP_SCALE] resolution and scaled up. */
private const val BACKDROP_SCALE = 4f

/** Live-blur input resolution: a third of the pixels, plenty for a soft frosted blur. */
internal const val LIVE_INPUT_SCALE = 0.35f

/**
 * App-wide backdrop: the base colour with four large, soft colour orbs (the bottom blur layer).
 * Drawn once per size or palette change (cached), never per frame.
 */
@Composable
fun GlassBackground(modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    val p = MindColors
    Box(modifier.fillMaxSize()) {
        BackdropLayer(p)
        content()
    }
}

/** The orbs themselves; only this node recomposes when the visible screen (blur owner) changes. */
@Composable
private fun BackdropLayer(p: MindPalette) {
    val owner = LocalBackdropHaze.current.state
    Box(
        Modifier
            .fillMaxSize()
            .glassSource(owner, GlassLayer.BACKDROP)
            // The four soft light pools are painted once (per size or palette) into a small
            // bitmap at a quarter of the screen's resolution, and each frame just draws that one
            // bitmap stretched to full size: smooth gradients lose nothing when scaled up, and
            // there's no offscreen layer or four full-screen gradient fills on every frame.
            .drawWithCache {
                val bw = (size.width / BACKDROP_SCALE).toInt().coerceAtLeast(1)
                val bh = (size.height / BACKDROP_SCALE).toInt().coerceAtLeast(1)
                val bitmap = ImageBitmap(bw, bh)
                CanvasDrawScope().draw(this, layoutDirection, Canvas(bitmap), Size(bw.toFloat(), bh.toFloat())) {
                    val w = this.size.width
                    val h = this.size.height
                    fun orb(color: Color, x: Float, y: Float, r: Float) =
                        Brush.radialGradient(listOf(color, color.copy(alpha = 0f)), center = Offset(x, y), radius = r)
                    // A soft mesh of four light pools, so translucent glass always has colour to show.
                    drawRect(p.Background)
                    drawRect(orb(p.OrbAmber, w * 0.12f, h * 0.06f, w * 0.9f))
                    drawRect(orb(p.OrbSky, w * 0.95f, h * 0.12f, w * 0.7f))
                    drawRect(orb(p.OrbRose, w * 1.05f, h * 0.5f, w * 0.8f))
                    drawRect(orb(p.OrbViolet, w * 0.1f, h * 0.92f, w * 0.95f))
                }
                val full = IntSize(size.width.toInt(), size.height.toInt())
                onDrawBehind { drawImage(bitmap, dstSize = full, filterQuality = FilterQuality.Low) }
            },
    )
}

/**
 * Makes the current Compose dialog window an iOS-style sheet: the app behind it is blurred
 * (window blur-behind, Android 12+) with a light dim, matching the floating pill's system blur.
 * Call from inside any Dialog / AlertDialog content.
 */
@Composable
fun DialogBackdropBlur(radius: Dp = 28.dp) {
    val view = LocalView.current
    val enabled = LocalGlassBlur.current.enabled
    val radiusPx = with(LocalDensity.current) { radius.roundToPx() }
    DisposableEffect(view, enabled) {
        val window = (view.parent as? DialogWindowProvider)?.window
        if (window != null && enabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            window.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
            val lp = window.attributes
            lp.blurBehindRadius = radiusPx
            lp.dimAmount = 0.22f
            window.attributes = lp
        }
        onDispose { }
    }
}

/**
 * Content wrapper for custom dialogs: blurs the app behind, springs the card in, and switches
 * in-window glass to its tint (Haze can't sample another window, the window blur does that job).
 */
@Composable
fun GlassDialogContent(content: @Composable () -> Unit) {
    DialogBackdropBlur()
    // The entrance is draw-only (graphics layer), never a layout animation: dialog windows wrap
    // their content, so a size-changing entrance would make the window re-measure repeatedly.
    val appear = remember { Animatable(0f) }
    LaunchedEffect(Unit) { appear.animateTo(1f, MindMotion.bouncy(0.001f)) }
    CompositionLocalProvider(LocalScreenHaze provides null) {
        Box(
            Modifier.graphicsLayer {
                val t = appear.value
                alpha = t.coerceIn(0f, 1f)
                val s = 0.9f + 0.1f * t
                scaleX = s
                scaleY = s
            },
        ) { content() }
    }
}

/** Fluid press feedback: the element sinks slightly while pressed and springs back. */
@Composable
fun Modifier.fluidPress(interactionSource: InteractionSource): Modifier {
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by androidx.compose.animation.core.animateFloatAsState(
        if (pressed) 0.94f else 1f, MindMotion.bouncy(0.001f), label = "press",
    )
    // Both values are read inside the layer block (draw phase): a press never recomposes or
    // re-lays out anything; it's a GPU transform at any refresh rate.
    return this.graphicsLayer {
        scaleX = scale
        scaleY = scale
        // A touch of dim as it presses in (1 at rest, 0.88 fully pressed).
        alpha = 1f - (1f - scale) * 2f
    }
}

/**
 * A soft brand glow behind the content: radial coral light fading through soft coral to nothing. The
 * gradient is built once per size and colour (drawWithCache) and [intensity] (0..1) is read in the
 * draw phase, so a pulsing glow redraws one cached circle per frame: no allocation, no
 * recomposition. Not clipped by the content's bounds, so give it room (or a parent that doesn't clip).
 */
fun Modifier.glow(
    color: Color = Brand.Coral,
    secondary: Color = Brand.CoralSoft,
    radiusScale: Float = 0.75f,
    intensity: () -> Float = { 1f },
): Modifier = this.drawWithCache {
    val radius = size.minDimension * radiusScale
    val middle = Offset(size.width / 2f, size.height / 2f)
    val brush = Brush.radialGradient(
        0f to color.copy(alpha = 0.42f),
        0.55f to secondary.copy(alpha = 0.16f),
        1f to Color.Transparent,
        center = middle,
        radius = radius,
    )
    onDrawBehind {
        val a = intensity().coerceIn(0f, 1f)
        if (a > 0.01f) drawCircle(brush, radius = radius, center = middle, alpha = a)
    }
}
