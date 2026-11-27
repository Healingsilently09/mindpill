package com.mindpill.app.service

import android.app.Dialog
import android.content.Context
import android.graphics.PixelFormat
import android.os.Build
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.Window
import android.view.WindowManager
import androidx.annotation.LayoutRes
import androidx.annotation.RequiresApi
import com.mindpill.app.R
import java.util.function.Consumer

/**
 * A small overlay window with a frosted-glass background.
 *
 * On Android 12+ the system blurs whatever app is behind the pill in real time
 * ([Window.setBackgroundBlurRadius]), clipped to the pill's rounded outline. That blur needs a
 * real [Window], which a plain `WindowManager.addView` doesn't give us, so the pill lives in an
 * undimmed, non-focusable overlay [Dialog]. When blur is unavailable (older Android, low-end
 * devices, Battery Saver) it falls back to a denser frosted tint and switches back live when the
 * system re-enables blur. Only the background is blurred: the content on top stays crisp.
 */
class GlassPillWindow(context: Context, @LayoutRes layout: Int) {

    private val dialog = Dialog(context, R.style.Theme_MindPill_GlassPill)
    private val window: Window = checkNotNull(dialog.window)
    private val windowManager = context.getSystemService(WindowManager::class.java)
    private val blurRadiusPx = (BLUR_RADIUS_DP * context.resources.displayMetrics.density).toInt()
    private var blurListener: Consumer<Boolean>? = null

    val content: View = LayoutInflater.from(dialog.context).inflate(layout, null, false)

    val x: Int get() = window.attributes.x
    val y: Int get() = window.attributes.y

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

    /** Shows the pill at the given position. Returns false if the system refused the window. */
    fun show(x: Int, y: Int): Boolean = runCatching {
        moveTo(x, y)
        dialog.show()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) listenForBlurChanges()
    }.isSuccess

    fun moveTo(x: Int, y: Int) {
        val lp = window.attributes
        lp.x = x
        lp.y = y
        window.attributes = lp
    }

    fun dismiss() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) stopListening()
        runCatching { dialog.dismiss() }
    }

    private fun isBlurAvailable(): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && windowManager.isCrossWindowBlurEnabled

    private fun applyGlass(blur: Boolean) {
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
        const val BLUR_RADIUS_DP = 24
    }
}
