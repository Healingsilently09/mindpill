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
 */
object MindMotion {
    /** Default for most UI: settles quickly with no visible overshoot. */
    fun <T> standard(visibilityThreshold: T? = null): FiniteAnimationSpec<T> =
        spring(dampingRatio = 0.86f, stiffness = Spring.StiffnessMediumLow, visibilityThreshold = visibilityThreshold)

    /** Playful, with a small overshoot: mascot, badges, selection pops. */
    fun <T> bouncy(visibilityThreshold: T? = null): FiniteAnimationSpec<T> =
        spring(dampingRatio = 0.62f, stiffness = Spring.StiffnessMediumLow, visibilityThreshold = visibilityThreshold)

    /** Fast and crisp: fades out, small state toggles. */
    fun <T> quick(visibilityThreshold: T? = null): FiniteAnimationSpec<T> =
        spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMedium, visibilityThreshold = visibilityThreshold)

    /** Slow, calm settling for big data changes (ring, charts). */
    fun <T> calm(visibilityThreshold: T? = null): FiniteAnimationSpec<T> =
        spring(dampingRatio = 0.9f, stiffness = Spring.StiffnessLow, visibilityThreshold = visibilityThreshold)

    /**
     * Screen changes: critically damped and stiff, settling in about 200-250 ms with no bounce.
     * Transform-only (fade/scale/slide on the GPU), so no layer or blur work during navigation.
     */
    fun <T> screen(visibilityThreshold: T? = null): FiniteAnimationSpec<T> =
        spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMedium, visibilityThreshold = visibilityThreshold)

    val screenOffset: FiniteAnimationSpec<IntOffset> = screen(IntOffset.VisibilityThreshold)

    val offset: FiniteAnimationSpec<IntOffset> = standard(IntOffset.VisibilityThreshold)
    val size: FiniteAnimationSpec<IntSize> = standard(IntSize.VisibilityThreshold)
}
