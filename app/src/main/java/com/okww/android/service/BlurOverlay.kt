package com.okww.android.service

import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.PixelFormat
import android.hardware.input.InputManager
import android.os.Build
import android.util.Base64
import android.util.Log
import android.view.Gravity
import android.view.WindowManager
import android.widget.ImageView
import com.okww.android.engine.BlurEvent
import kotlin.math.ceil
import kotlin.math.floor

/**
 * Shows the engine's blur patches (Basic Options › Enable Blur, ok-script's blur overlay) over the game: one
 * non-touchable overlay window per patch, placed at the patch's frame position scaled to the display.
 */
class BlurOverlay(private val context: Context) {
    private val wm = context.getSystemService(WindowManager::class.java)
    private val views = ArrayList<ImageView>()

    /**
     * Android 12+ drops touches that pass through another app's overlay unless it is at most this opaque (0.8 by
     * default), so the patch cannot be fully opaque without blocking the game under it.
     */
    private val alpha: Float =
        if (Build.VERSION.SDK_INT >= 31) context.getSystemService(InputManager::class.java)?.maximumObscuringOpacityForTouch ?: 0.8f
        else 1f

    fun show(event: BlurEvent) {
        if (event.width <= 0 || event.height <= 0) return clear()
        val bounds = wm.currentWindowMetrics.bounds
        val sx = bounds.width().toDouble() / event.width
        val sy = bounds.height().toDouble() / event.height
        while (views.size > event.patches.size) remove(views.removeAt(views.lastIndex))
        for ((i, p) in event.patches.withIndex()) {
            val bytes = Base64.decode(p.png, Base64.DEFAULT)
            val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: continue
            val x = floor(p.x * sx).toInt()
            val y = floor(p.y * sy).toInt()
            val lp = params(x, y, ceil((p.x + p.width) * sx).toInt() - x, ceil((p.y + p.height) * sy).toInt() - y)
            if (i < views.size) {
                views[i].setImageBitmap(bitmap)
                runCatching { wm.updateViewLayout(views[i], lp) }
            } else {
                val v = ImageView(context).apply {
                    scaleType = ImageView.ScaleType.FIT_XY
                    setImageBitmap(bitmap)
                }
                runCatching { wm.addView(v, lp) }
                    .onSuccess { views += v }
                    .onFailure { Log.w("BlurOverlay", "cannot add the blur window", it) }
            }
        }
    }

    fun clear() {
        views.forEach { remove(it) }
        views.clear()
    }

    private fun remove(v: ImageView) {
        runCatching { wm.removeViewImmediate(v) }
    }

    private fun params(x: Int, y: Int, w: Int, h: Int) = WindowManager.LayoutParams(
        w, h,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
        PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = Gravity.TOP or Gravity.START
        this.x = x
        this.y = y
        title = "OK-WUWA blur"
        alpha = this@BlurOverlay.alpha
        layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
    }
}
