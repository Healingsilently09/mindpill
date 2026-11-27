@file:OptIn(ExperimentalHazeApi::class)

package com.mindpill.app.ui.components

import android.app.ActivityManager
import android.os.Build
import android.view.WindowManager
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloat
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.content.ContextCompat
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
import java.util.function.Consumer

/**
 * Live blur for glass surfaces. [state] is shared by every blur source and effect in a window.
 * [enabled] follows the same device signal as the floating pill: Android 12+ with cross-window
 * blur available (off on low-RAM devices, in Battery Saver, or when the system disables it).
 */
@Immutable
data class GlassBlur(val state: HazeState?, val enabled: Boolean) {
    val active: Boolean get() = enabled && state != null
}

val LocalGlassBlur = staticCompositionLocalOf { GlassBlur(state = null, enabled = false) }

/** Blur layers: the ambient backdrop sits below the screen content; floating chrome sits above both. */
object GlassLayer {
    const val BACKDROP = 0f
    const val CONTENT = 1f
}

private val CardBlur = 22.dp
private val StrongBlur = 30.dp

/** True while the device can render live blur; updates when the system toggles it. */
@Composable
fun rememberBlurAvailable(): Boolean {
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
 * Frosted glass surface with soft elevation.
 *
 * With live blur: the content behind is blurred in real time (Haze, GPU RenderEffect), then
 * tinted at the same opacity as the floating pill's glass. Without it: the pill's denser
 * fallback tint. Both get the pill's sheen and light-catching rim, plus a soft shadow.
 */
@Composable
fun Modifier.glass(shape: Shape, strong: Boolean = false, elevation: Dp = if (strong) 14.dp else 6.dp): Modifier {
    val p = MindColors
    val blur = LocalGlassBlur.current
    val lifted = if (elevation > 0.dp) {
        this.shadow(elevation, shape, clip = false, ambientColor = p.Shadow, spotColor = p.Shadow)
    } else {
        this
    }
    return if (blur.active) {
        val style = HazeStyle(
            backgroundColor = p.Background,
            tint = HazeTint(if (strong) p.BlurTintStrong else p.BlurTint),
            blurRadius = if (strong) StrongBlur else CardBlur,
            noiseFactor = 0.05f,
        )
        lifted
            .clip(shape)
            .hazeEffect(state = blur.state!!, style = style) { inputScale = HazeInputScale.Auto }
            .glassFinish(p, shape)
    } else {
        lifted.glassTint(p, shape, strong)
    }
}

/** Pill-matched fallback tint (no live blur). Also usable outside composition. */
fun Modifier.glassTint(palette: MindPalette, shape: Shape, strong: Boolean = false): Modifier {
    val body = if (strong) {
        Brush.verticalGradient(listOf(palette.GlassStrong, palette.GlassStrong))
    } else {
        Brush.verticalGradient(listOf(palette.GlassTop, palette.GlassBottom))
    }
    return this.clip(shape).background(body, shape).glassFinish(palette, shape)
}

/** Sheen from the top plus a gradient rim: the "light on glass" layer shared by every surface. */
private fun Modifier.glassFinish(palette: MindPalette, shape: Shape, rim: Dp = 1.dp): Modifier {
    val sheen = Brush.verticalGradient(0f to palette.GlassSheen, 0.45f to Color.Transparent)
    val edge = Brush.verticalGradient(listOf(palette.GlassRimTop, palette.GlassRimBottom))
    return this.background(sheen, shape).border(rim, edge, shape)
}

/** Registers this node's content as a blur source at [layer] (no-op when blur is off). */
@Composable
fun Modifier.glassSource(layer: Float): Modifier {
    val blur = LocalGlassBlur.current
    return if (blur.active) this.hazeSource(blur.state!!, zIndex = layer) else this
}

/**
 * App-wide backdrop: the base colour with three large, soft colour orbs (the bottom blur layer).
 * Drawn once per size or palette change (cached), never per frame.
 */
@Composable
fun GlassBackground(modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    val p = MindColors
    Box(modifier.fillMaxSize()) {
        Box(
            Modifier
                .fillMaxSize()
                .glassSource(GlassLayer.BACKDROP)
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
        )
        content()
    }
}

/**
 * Screen-transition depth blur: a screen that is entering or leaving is blurred, springing to
 * sharp once it settles. Blur is applied only while moving, so idle screens cost nothing.
 */
@Composable
fun AnimatedVisibilityScope.transitionBlur(maxRadius: Dp = 18.dp): Modifier {
    if (!LocalGlassBlur.current.enabled) return Modifier
    val maxPx = with(LocalDensity.current) { maxRadius.toPx() }
    val radius = transition.animateFloat(transitionSpec = { MindMotion.standard() }, label = "screenBlur") {
        if (it == EnterExitState.Visible) 0f else maxPx
    }
    return Modifier.graphicsLayer {
        val r = radius.value
        renderEffect = if (r > 0.5f) BlurEffect(r, r, TileMode.Decal) else null
    }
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
    val outer = LocalGlassBlur.current
    CompositionLocalProvider(LocalGlassBlur provides GlassBlur(state = null, enabled = outer.enabled)) {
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
    return this.graphicsLayer {
        scaleX = scale
        scaleY = scale
    }
}
