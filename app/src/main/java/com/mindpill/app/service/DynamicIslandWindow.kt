package com.mindpill.app.service

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import com.mindpill.app.R
import com.mindpill.app.domain.island.IslandPlacement
import com.mindpill.app.domain.island.ScreenBox

/**
 * The Dynamic Island: a black Liquid Glass capsule at the top centre of the screen, separate from
 * the Reels/Shorts Brain Pill (which lives at a screen edge), so both can show at once.
 *
 * Placement ([IslandPlacement]): centred, below the status bar and any top camera cutout (so it
 * works on centre punch-holes, corner holes and notches alike), and below the Brain Pill if the
 * pill is parked where the capsule would be.
 *
 * Compact: emoji, a short title and the countdown (or a playing indicator). Tap to expand into a
 * wider card with controls; tap again, tap outside, or wait a few seconds to collapse. Motion is
 * transform-only (scale on the content), never a window animation.
 */
@SuppressLint("ClickableViewAccessibility")
class DynamicIslandWindow(private val context: Context, private val listener: Listener) {

    interface Listener {
        fun onPrimaryAction()
        fun onStop()
        fun onSecondaryAction()
        fun onOpenApp()
    }

    data class Content(
        val emoji: String,
        val title: String,
        val detail: String,
        val primaryIcon: Int,
        val primaryLabel: String,
        val secondaryEmoji: String? = null,
        val secondaryIcon: Int? = null,
        val secondaryLabel: String? = null,
    )

    private val wm = context.getSystemService(WindowManager::class.java)
    private val density = context.resources.displayMetrics.density
    private fun dp(v: Float) = (v * density).toInt()

    private val emojiView = text(17f, bold = false)
    private val titleView = text(13f, bold = true).apply { maxWidth = dp(150f) }
    private val detailView = text(13f, bold = true).apply { setTextColor(ACCENT) }
    private val secondaryView = text(13f, bold = false)
    private val primaryButton = button()
    private val stopButton = button().apply {
        setImageResource(R.drawable.ic_island_stop)
        contentDescription = "Stop"
        setOnClickListener { listener.onStop() }
    }
    private val secondaryButton = button()
    private val controls = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        visibility = View.GONE
        setPadding(dp(4f), 0, 0, 0)
        addView(primaryButton)
        addView(stopButton)
        addView(secondaryButton)
    }

    private val capsule = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = dp(34f)
        setPadding(dp(14f), dp(5f), dp(14f), dp(5f))
        background = capsuleBackground()
        addView(emojiView)
        addView(space(8f))
        addView(titleView)
        addView(space(10f))
        addView(detailView)
        addView(space(6f))
        addView(secondaryView)
        addView(controls)
        setOnClickListener { toggle() }
        setOnLongClickListener {
            listener.onOpenApp()
            true
        }
    }

    private val root = object : android.widget.FrameLayout(context) {
        override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
            if (ev.action == MotionEvent.ACTION_OUTSIDE) {
                collapse()
                return false
            }
            return super.dispatchTouchEvent(ev)
        }
    }.apply {
        addView(capsule, android.widget.FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        clipChildren = false
    }

    private var attached = false
    private var expanded = false
    private var params: WindowManager.LayoutParams? = null
    private var avoid: ScreenBox? = null
    private val collapseLater = Runnable { collapse() }

    val isShowing: Boolean get() = attached

    fun show(content: Content) {
        render(content)
        if (attached) return
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = placementTop()
            title = "MindPill Dynamic Island"
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
                // Positioned below the cutout ourselves; never let the system shift it into it.
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        if (runCatching { wm.addView(root, lp) }.isFailure) return
        params = lp
        attached = true
        // Grow in from the centre.
        capsule.scaleX = 0.4f
        capsule.scaleY = 0.4f
        capsule.alpha = 1f
        capsule.animate().scaleX(1f).scaleY(1f).setDuration(320).setInterpolator(OvershootInterpolator(1.2f)).withLayer().start()
    }

    fun update(content: Content) {
        if (attached) render(content)
    }

    /** Keep clear of this rectangle (the Brain Pill), re-placing the capsule if needed. */
    fun avoid(box: ScreenBox?) {
        if (box == avoid) return
        avoid = box
        reposition()
    }

    /** Moves the window only when its target position actually changes (no per-frame relayout). */
    private fun reposition() {
        val lp = params ?: return
        if (!attached) return
        val y = placementTop()
        if (y != lp.y) {
            lp.y = y
            runCatching { wm.updateViewLayout(root, lp) }
        }
    }

    private fun placementTop(): Int {
        // Room for the expanded capsule, so the decision doesn't flip on every tap or tick.
        val width = dp(EXPANDED_WIDTH_DP)
        val height = dp(EXPANDED_HEIGHT_DP)
        val (statusBottom, cutouts) = topInsets()
        return IslandPlacement.top(
            screenWidth = context.resources.displayMetrics.widthPixels,
            statusBarBottom = statusBottom,
            topCutouts = cutouts,
            islandWidth = width,
            islandHeight = height,
            gap = dp(6f),
            cutoutPadding = dp(4f),
            pill = avoid,
        )
    }

    /**
     * Status bar height and the top display-cutout rectangles (punch-holes, notches). OEM builds
     * differ in what they report (some return no cutout from window metrics, or a 0 status-bar
     * inset in immersive states), so this takes the most cautious answer from every source.
     */
    private fun topInsets(): Pair<Int, List<ScreenBox>> {
        val screenHeight = context.resources.displayMetrics.heightPixels
        var status = statusBarHeight()
        val rects = ArrayList<android.graphics.Rect>()
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
            runCatching {
                val insets = wm.currentWindowMetrics.windowInsets
                status = maxOf(status, insets.getInsets(android.view.WindowInsets.Type.statusBars()).top)
                insets.displayCutout?.boundingRects?.let(rects::addAll)
            }
        }
        if (rects.isEmpty() && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
            runCatching {
                val dm = context.getSystemService(android.hardware.display.DisplayManager::class.java)
                dm.getDisplay(android.view.Display.DEFAULT_DISPLAY)?.cutout?.boundingRects?.let(rects::addAll)
            }
        }
        val top = rects.filter { it.top < screenHeight / 4 }.map { ScreenBox(it.left, it.top, it.right, it.bottom) }
        return status to top
    }

    fun hide() {
        if (!attached) return
        root.removeCallbacks(collapseLater)
        capsule.animate().cancel()
        capsule.animate().scaleX(0.3f).scaleY(0.3f).setDuration(160).setInterpolator(DecelerateInterpolator()).withLayer()
            .withEndAction { detach() }.start()
    }

    fun detach() {
        if (!attached) return
        attached = false
        expanded = false
        params = null
        controls.visibility = View.GONE
        runCatching { wm.removeView(root) }
    }

    private fun render(c: Content) {
        emojiView.text = c.emoji
        titleView.text = c.title
        detailView.text = c.detail
        primaryButton.setImageResource(c.primaryIcon)
        primaryButton.contentDescription = c.primaryLabel
        primaryButton.setOnClickListener {
            listener.onPrimaryAction()
            bumpCollapse()
        }
        if (c.secondaryEmoji != null) {
            secondaryView.text = c.secondaryEmoji
            secondaryView.visibility = if (expanded) View.GONE else View.VISIBLE
        } else {
            secondaryView.visibility = View.GONE
        }
        if (c.secondaryIcon != null) {
            secondaryButton.visibility = View.VISIBLE
            secondaryButton.setImageResource(c.secondaryIcon)
            secondaryButton.contentDescription = c.secondaryLabel
            secondaryButton.setOnClickListener {
                listener.onSecondaryAction()
                bumpCollapse()
            }
        } else {
            secondaryButton.visibility = View.GONE
        }
        capsule.contentDescription = "${c.title}, ${c.detail}. Tap for controls"
    }

    private fun toggle() = if (expanded) collapse() else expand()

    private fun expand() {
        if (expanded) return
        expanded = true
        controls.visibility = View.VISIBLE
        secondaryView.visibility = View.GONE
        pop()
        bumpCollapse()
    }

    private fun collapse() {
        if (!expanded) return
        expanded = false
        root.removeCallbacks(collapseLater)
        controls.visibility = View.GONE
        if (secondaryView.text.isNotEmpty()) secondaryView.visibility = View.VISIBLE
        pop()
    }

    private fun bumpCollapse() {
        root.removeCallbacks(collapseLater)
        root.postDelayed(collapseLater, AUTO_COLLAPSE_MS)
    }

    /** A small spring on the content as the capsule changes size: GPU layer, no relayout loops. */
    private fun pop() {
        capsule.animate().cancel()
        capsule.scaleX = 0.94f
        capsule.scaleY = 0.94f
        capsule.animate().scaleX(1f).scaleY(1f).setDuration(260).setInterpolator(OvershootInterpolator(1.6f)).withLayer().start()
    }

    private fun capsuleBackground(): LayerDrawable {
        val radius = dp(40f).toFloat()
        // Deep glass body (iOS islands are near-black), a faint top sheen and a crisp rim.
        val body = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0xF2141210.toInt(), 0xF5050505.toInt())).apply {
            cornerRadius = radius
        }
        val sheen = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0x30FFFFFF, 0x00FFFFFF, 0x00FFFFFF)).apply {
            cornerRadius = radius
        }
        val rim = GradientDrawable().apply {
            cornerRadius = radius
            setColor(Color.TRANSPARENT)
            setStroke(dp(1f).coerceAtLeast(1), 0x40FFFFFF)
        }
        return LayerDrawable(arrayOf(body, sheen, rim))
    }

    private fun text(sizeSp: Float, bold: Boolean) = TextView(context).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
        setTextColor(Color.WHITE)
        if (bold) typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        maxLines = 1
        ellipsize = android.text.TextUtils.TruncateAt.END
        includeFontPadding = false
    }

    private fun button() = ImageButton(context).apply {
        layoutParams = LinearLayout.LayoutParams(dp(36f), dp(36f)).apply { marginStart = dp(4f) }
        background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(0x33FFFFFF)
        }
        setColorFilter(Color.WHITE)
        scaleType = android.widget.ImageView.ScaleType.CENTER_INSIDE
        setPadding(dp(8f), dp(8f), dp(8f), dp(8f))
    }

    private fun space(widthDp: Float) = View(context).apply { layoutParams = LinearLayout.LayoutParams(dp(widthDp), 1) }

    private fun statusBarHeight(): Int {
        val id = context.resources.getIdentifier("status_bar_height", "dimen", "android")
        return if (id > 0) context.resources.getDimensionPixelSize(id) else dp(24f)
    }

    private companion object {
        const val ACCENT = 0xFFF3B768.toInt()
        const val AUTO_COLLAPSE_MS = 5_000L
        const val EXPANDED_WIDTH_DP = 300f
        const val EXPANDED_HEIGHT_DP = 46f
    }
}
