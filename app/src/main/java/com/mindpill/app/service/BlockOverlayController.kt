package com.mindpill.app.service

import android.accessibilityservice.AccessibilityService
import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.view.ContextThemeWrapper
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.WindowManager
import android.view.animation.AccelerateDecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import com.mindpill.app.R
import com.mindpill.app.domain.BlockDecision
import com.mindpill.app.domain.Platform
import java.time.format.DateTimeFormatter

/**
 * Full-screen "Breathe & Refocus" overlay drawn as an accessibility overlay, so it needs no extra
 * permission and stays on top while the user is redirected away from blocked content.
 */
class BlockOverlayController(private val service: AccessibilityService) {

    private val windowManager = service.getSystemService(WindowManager::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private var root: View? = null
    private var breathAnimator: ValueAnimator? = null
    private var countdown: Runnable? = null

    val isShowing: Boolean get() = root != null

    fun showBlock(decision: BlockDecision, platform: Platform) {
        val until = decision.until?.let { "until ${it.format(TIME_FORMAT)}" }.orEmpty()
        show(
            tag = "${decision.reason?.title?.uppercase() ?: "LOCKED"} · ${platform.surfaceName.uppercase()}",
            title = "${platform.surfaceName} are locked",
            subtitle = listOfNotNull(decision.detail, until.ifEmpty { null }).joinToString("\n"),
            brain = R.drawable.brain_worried,
            seconds = 0,
            button = "Go somewhere calmer",
        )
    }

    fun showLongVideoBlock(decision: BlockDecision) {
        val until = decision.until?.let { "until ${it.format(TIME_FORMAT)}" }
        show(
            tag = "${decision.reason?.title?.uppercase() ?: "LOCKED"} · LONG VIDEOS",
            title = "Long videos are done for today",
            subtitle = listOfNotNull(decision.detail, until).joinToString("\n"),
            brain = R.drawable.brain_dizzy,
            seconds = 0,
            button = "Go somewhere calmer",
        )
    }

    fun showShield(strictSeconds: Int) {
        show(
            tag = "BREATHE & REFOCUS",
            title = "Let's step away",
            subtitle = "This page was blocked by your 18+ Shield.\nTake a slow breath. You're in control.",
            brain = R.drawable.brain_focused,
            seconds = strictSeconds,
            button = "Take me back",
        )
    }

    private fun show(tag: String, title: String, subtitle: String, brain: Int, seconds: Int, button: String) {
        dismiss()
        val themed = ContextThemeWrapper(service, android.R.style.Theme_Material_NoActionBar)
        val container = object : FrameLayout(themed) {
            // Swallow Back so a strict countdown cannot be skipped.
            override fun dispatchKeyEvent(event: KeyEvent): Boolean =
                if (event.keyCode == KeyEvent.KEYCODE_BACK) true else super.dispatchKeyEvent(event)
        }
        val view = LayoutInflater.from(themed).inflate(R.layout.overlay_block, container, true)
        view.findViewById<TextView>(R.id.overlay_tag).text = tag
        view.findViewById<TextView>(R.id.overlay_title).text = title
        view.findViewById<TextView>(R.id.overlay_subtitle).text = subtitle
        view.findViewById<ImageView>(R.id.overlay_brain).setImageResource(brain)
        val buttonView = view.findViewById<TextView>(R.id.overlay_button)
        buttonView.setOnClickListener {
            service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
            dismiss()
        }
        startBreathing(view.findViewById(R.id.overlay_breath), view.findViewById(R.id.overlay_breath_text))
        startCountdown(buttonView, button, seconds)

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        )
        runCatching { windowManager.addView(container, params) }
            .onSuccess { root = container }
    }

    private fun startBreathing(circle: View, label: TextView) {
        breathAnimator = ValueAnimator.ofFloat(0.62f, 1f).apply {
            duration = BREATH_MS
            repeatMode = ValueAnimator.REVERSE
            repeatCount = ValueAnimator.INFINITE
            interpolator = AccelerateDecelerateInterpolator()
            var inhaling = true
            addUpdateListener {
                val s = it.animatedValue as Float
                circle.scaleX = s
                circle.scaleY = s
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationRepeat(animation: Animator) {
                    inhaling = !inhaling
                    label.text = if (inhaling) "Breathe in…" else "Breathe out…"
                }
            })
            start()
        }
    }

    private fun startCountdown(button: TextView, label: String, seconds: Int) {
        if (seconds <= 0) {
            button.isEnabled = true
            button.text = label
            return
        }
        var remaining = seconds
        button.isEnabled = false
        val tick = object : Runnable {
            override fun run() {
                if (remaining <= 0) {
                    button.isEnabled = true
                    button.text = label
                    return
                }
                button.text = "Breathe with me · ${remaining}s"
                remaining--
                handler.postDelayed(this, 1000)
            }
        }
        countdown = tick
        tick.run()
    }

    fun dismiss() {
        countdown?.let(handler::removeCallbacks)
        countdown = null
        breathAnimator?.cancel()
        breathAnimator = null
        root?.let { runCatching { windowManager.removeView(it) } }
        root = null
    }

    private companion object {
        const val BREATH_MS = 4000L
        val TIME_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("h:mm a")
    }
}
