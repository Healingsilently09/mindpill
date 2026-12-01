package com.mindpill.app.ui.theme

import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.spring
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize

/**
 * Shared spring physics. Springs have no fixed duration: Compose steps them on every display
 * frame from the device's real frame clock, so motion stays smooth at 60, 90, 120, 144 or 185 Hz
 * and settles naturally when interrupted (no restart jank like time-based tweens).
 *
 * Tuned for a 60 Hz budget: stiffer springs settle in fewer frames, and every float animation
 * stops once it is within [MIN_FLOAT_THRESHOLD] of its target (a fraction of a pixel on any
 * screen) instead of spending a dozen invisible frames on the last 0.1%.
 */
object MindMotion {
    /** Below this, a 0..1 animation's remaining distance is invisible: stop there. */
    private const val MIN_FLOAT_THRESHOLD = 0.004f

    // Stiffness between Compose's presets: MediumLow (400) felt floaty at 60 Hz, Medium (1500)
    // is for small toggles. Measured in frames: ~14 at 60 Hz instead of ~22 for a full move.
    private const val STIFFNESS_UI = 700f
    private const val STIFFNESS_CALM = 380f

    @Suppress("UNCHECKED_CAST")
    private fun <T> threshold(t: T?): T? =
        if (t is Float && t < MIN_FLOAT_THRESHOLD) MIN_FLOAT_THRESHOLD as T else t

    /** Default for most UI: settles quickly with no visible overshoot. */
    fun <T> standard(visibilityThreshold: T? = null): FiniteAnimationSpec<T> =
        spring(dampingRatio = 0.9f, stiffness = STIFFNESS_UI, visibilityThreshold = threshold(visibilityThreshold))

    /** Playful, with a small overshoot: mascot, badges, selection pops. */
    fun <T> bouncy(visibilityThreshold: T? = null): FiniteAnimationSpec<T> =
        spring(dampingRatio = 0.68f, stiffness = STIFFNESS_UI, visibilityThreshold = threshold(visibilityThreshold))

    /** Fast and crisp: fades out, small state toggles. */
    fun <T> quick(visibilityThreshold: T? = null): FiniteAnimationSpec<T> =
        spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMedium, visibilityThreshold = threshold(visibilityThreshold))

    /** Calm settling for big data changes (ring, charts), still done in well under half a second. */
    fun <T> calm(visibilityThreshold: T? = null): FiniteAnimationSpec<T> =
        spring(dampingRatio = 0.95f, stiffness = STIFFNESS_CALM, visibilityThreshold = threshold(visibilityThreshold))

    /**
     * Screen changes: critically damped and stiff, settling in about 200 ms with no bounce.
     * Transform-only (fade/scale/slide on the GPU), so no layer or blur work during navigation.
     */
    fun <T> screen(visibilityThreshold: T? = null): FiniteAnimationSpec<T> =
        spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMedium, visibilityThreshold = threshold(visibilityThreshold))

    val screenOffset: FiniteAnimationSpec<IntOffset> = screen(IntOffset.VisibilityThreshold)

    val offset: FiniteAnimationSpec<IntOffset> = standard(IntOffset.VisibilityThreshold)
    val size: FiniteAnimationSpec<IntSize> = standard(IntSize.VisibilityThreshold)
}
