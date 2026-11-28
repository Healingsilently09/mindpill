package com.mindpill.app.service

import android.animation.Animator
import android.animation.TimeInterpolator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.app.Dialog
import android.content.Context
import android.graphics.PixelFormat
import android.os.Build
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.Window
import android.view.WindowManager
import android.view.animation.AccelerateInterpolator
import android.view.animation.OvershootInterpolator
import androidx.annotation.LayoutRes
import androidx.annotation.RequiresApi
import com.mindpill.app.R
import java.util.function.Consumer
import kotlin.math.roundToInt

/**
 * A small overlay window with a frosted-glass background.
 *
 * On Android 12+ the system blurs whatever app is behind the pill in real time
 * ([Window.setBackgroundBlurRadius]), clipped to the pill's rounded outline. That blur needs a
 * real [Window], which a plain `WindowManager.addView` doesn't give us, so the pill lives in an
 * undimmed, non-focusable overlay [Dialog]. When blur is unavailable (older Android, low-end
 * devices, Battery Saver) it falls back to a denser frosted tint and switches back live when the
 * system re-enables blur. Only the background is blurred: the content on top stays crisp.
 *
 * Motion is transform-only (scale + a short slide on the decor view; no alpha, no window animation):
 * the pill grows in from its centre with a slight overshoot and shrinks away on exit, and after a
 * drag it snaps to the nearest screen edge. The system blur region follows the view's transform,
 * so the blur radius is set once and never touched per frame (each change is a compositor
 * transaction, which is what used to make the reveal stutter).
 */
class GlassPillWindow(context: Context, @LayoutRes layout: Int) {

    private val dialog = Dialog(context, R.style.Theme_MindPill_GlassPill)
    private val window: Window = checkNotNull(dialog.window)
    private val windowManager = context.getSystemService(WindowManager::class.java)
    private val metrics = context.resources.displayMetrics
    private val blurRadiusPx = (BLUR_RADIUS_DP * metrics.density).toInt()
    private val edgeMarginPx = (EDGE_MARGIN_DP * metrics.density).roundToInt()
    private var blurListener: Consumer<Boolean>? = null
    private var blurActive = false
    private var glassApplied = false
    private val slidePx = SLIDE_DP * metrics.density
    private var reveal = 1f
    private var revealAnimator: ValueAnimator? = null
    private var snapAnimator: ValueAnimator? = null
    private var dismissed = false

    val content: View = LayoutInflater.from(dialog.context).inflate(layout, null, false)

    val x: Int get() = window.attributes.x
    val y: Int get() = window.attributes.y

    /** Where the pill sits on screen (null before its first layout), for the Dynamic Island. */
    fun bounds(): android.graphics.Rect? {
        val decor = window.decorView
        if (decor.width == 0 || decor.height == 0) return null
        return android.graphics.Rect(x, y, x + decor.width, y + decor.height)
    }

    init {
        dialog.setContentView(content)
        dialog.setCancelable(false)
        dialog.setCanceledOnTouchOutside(false)
        window.setType(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY)
        window.setFormat(PixelFormat.TRANSLUCENT)
        window.setLayout(WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT)
        window.setGravity(Gravity.TOP or Gravity.START)
        window.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        window.addFlags(
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
        )
        applyGlass(isBlurAvailable())
    }

    /** Shows the pill at the given position, growing in from its centre. False if the system refused. */
    fun show(x: Int, y: Int): Boolean = runCatching {
        moveTo(x, y)
        setReveal(0f)
        dialog.show()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) listenForBlurChanges()
        animateReveal(to = 1f, duration = REVEAL_IN_MS, interpolator = OvershootInterpolator(1.1f)) {}
    }.isSuccess

    fun moveTo(x: Int, y: Int) {
        val lp = window.attributes
        lp.x = x
        lp.y = y
        window.attributes = lp
    }

    /** Glides to the nearest left/right edge (and back inside the screen vertically). */
    fun snapToEdge(animate: Boolean = true, onSettled: (x: Int, y: Int) -> Unit = { _, _ -> }) {
        val decor = window.decorView
        val w = decor.width
        val h = decor.height
        if (w == 0 || h == 0) return
        val startX = x
        val startY = y
        val targetX = if (startX + w / 2 < metrics.widthPixels / 2) edgeMarginPx else metrics.widthPixels - w - edgeMarginPx
        val targetY = startY.coerceIn(edgeMarginPx, (metrics.heightPixels - h - edgeMarginPx).coerceAtLeast(edgeMarginPx))
        snapAnimator?.cancel()
        if (!animate) {
            moveTo(targetX, targetY)
            onSettled(targetX, targetY)
            return
        }
        snapAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = SNAP_MS
            interpolator = OvershootInterpolator(0.9f)
            addUpdateListener {
                val f = it.animatedValue as Float
                moveTo(startX + ((targetX - startX) * f).roundToInt(), startY + ((targetY - startY) * f).roundToInt())
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) = onSettled(targetX, targetY)
            })
            start()
        }
    }

    /** Stops an in-flight edge snap (e.g. when the user grabs the pill again). */
    fun cancelSnap() {
        snapAnimator?.cancel()
        snapAnimator = null
    }

    /** Shrinks away, then removes the window. */
    fun dismissAnimated() {
        if (dismissed) return
        cancelSnap()
        animateReveal(to = 0f, duration = REVEAL_OUT_MS, interpolator = AccelerateInterpolator()) { dismiss() }
    }

    /** Removes the window immediately. */
    fun dismiss() {
        if (dismissed) return
        dismissed = true
        revealAnimator?.cancel()
        cancelSnap()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) stopListening()
        runCatching { dialog.dismiss() }
    }

    private fun animateReveal(to: Float, duration: Long, interpolator: TimeInterpolator, onEnd: () -> Unit) {
        revealAnimator?.cancel()
        revealAnimator = ValueAnimator.ofFloat(reveal, to).apply {
            this.duration = duration
            this.interpolator = interpolator
            addUpdateListener { setReveal(it.animatedValue as Float) }
            addListener(object : AnimatorListenerAdapter() {
                private var cancelled = false
                override fun onAnimationCancel(animation: Animator) {
                    cancelled = true
                }
                override fun onAnimationEnd(animation: Animator) {
                    if (!cancelled) onEnd()
                }
            })
            start()
        }
    }

    /**
     * 0 = hidden, 1 = fully shown. Transform-only: scale from the centre plus a short upward slide.
     * Only RenderNode properties change here (no relayout, no blur or window-attribute updates).
     */
    private fun setReveal(f: Float) {
        reveal = f
        val decor = window.decorView
        val s = MIN_SCALE + (1f - MIN_SCALE) * f
        decor.scaleX = s
        decor.scaleY = s
        decor.translationY = (1f - f.coerceIn(0f, 1f)) * slidePx
    }

    private fun isBlurAvailable(): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && windowManager.isCrossWindowBlurEnabled

    /** Set once (and again only if the system turns blur on or off), never per animation frame. */
    private fun applyGlass(blur: Boolean) {
        if (glassApplied && blur == blurActive) return
        glassApplied = true
        blurActive = blur
        window.setBackgroundDrawableResource(if (blur) R.drawable.glass_pill_bg else R.drawable.glass_pill_bg_solid)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            window.setBackgroundBlurRadius(if (blur) blurRadiusPx else 0)
        }
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private fun listenForBlurChanges() {
        if (blurListener != null) return
        val listener = Consumer<Boolean> { enabled -> applyGlass(enabled) }
        windowManager.addCrossWindowBlurEnabledListener(dialog.context.mainExecutor, listener)
        blurListener = listener
    }

    @RequiresApi(Build.VERSION_CODES.S)
    private fun stopListening() {
        blurListener?.let { windowManager.removeCrossWindowBlurEnabledListener(it) }
        blurListener = null
    }

    private companion object {
        const val BLUR_RADIUS_DP = 20
        const val EDGE_MARGIN_DP = 8
        const val REVEAL_IN_MS = 280L
        const val REVEAL_OUT_MS = 160L
        const val MIN_SCALE = 0.01f
        const val SLIDE_DP = 10
        const val SNAP_MS = 260L
    }
}
