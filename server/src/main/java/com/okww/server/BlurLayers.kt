package com.okww.server

import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.view.Surface
import android.view.SurfaceControl
import com.okww.engine.core.Blur
import com.okww.engine.core.Log
import com.okww.rootsys.RootSys
import org.opencv.core.Mat
import org.opencv.imgproc.Imgproc
import java.nio.ByteBuffer
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max

/**
 * Basic Options › Enable Blur drawn by the root engine: one SurfaceFlinger layer per patch on the main display, above
 * every window.
 *
 * An app overlay window cannot do this job well: Android drops touches that pass through another app's overlay unless
 * it is at most 80 % opaque, so the UID would stay readable at 20 %. A layer of our own can be fully opaque (ok-script
 * paints its patches opaque) and still let every touch through: it is marked as a trusted overlay (allowed for root),
 * otherwise SurfaceFlinger's implicit input entry for buffer layers would block the touches under it. The display
 * mirror the frames come from copies the window hierarchy only, so the patches never end up in the engine's captures
 * (they do show in screenshots and screen recordings).
 */
class BlurLayers {
    private class Layer(val control: SurfaceControl, val surface: Surface, val width: Int, val height: Int)

    private val layers = ArrayList<Layer>()
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)

    /** Layers failed once: the app's overlay draws the patches for the rest of this engine's life. */
    @Volatile
    private var failed = false

    private val setLayerStack by lazy {
        SurfaceControl.Transaction::class.java.getMethod("setLayerStack", SurfaceControl::class.java, Int::class.javaPrimitiveType)
    }
    private val setTrustedOverlay by lazy {
        SurfaceControl.Transaction::class.java.getMethod("setTrustedOverlay", SurfaceControl::class.java, Boolean::class.javaPrimitiveType)
    }

    /** Shows [patches] (coordinates in a [frameWidth]x[frameHeight] frame); false if layers cannot be used. */
    @Synchronized
    fun show(frameWidth: Int, frameHeight: Int, patches: List<Blur.Patch>): Boolean {
        if (failed) return false
        if (frameWidth <= 0 || frameHeight <= 0) return true.also { clearLocked() }
        return try {
            val display = RootSys.mainDisplay() ?: error("no display info")
            val sx = display.width.toDouble() / frameWidth
            val sy = display.height.toDouble() / frameHeight
            while (layers.size > patches.size) release(layers.removeAt(layers.lastIndex))
            val t = SurfaceControl.Transaction()
            for ((i, p) in patches.withIndex()) {
                val x = floor(p.x * sx).toInt()
                val y = floor(p.y * sy).toInt()
                val w = max(1, ceil((p.x + p.width) * sx).toInt() - x)
                val h = max(1, ceil((p.y + p.height) * sy).toInt() - y)
                var layer = layers.getOrNull(i)
                if (layer != null && (layer.width != w || layer.height != h)) {
                    release(layer)
                    layer = null
                }
                if (layer == null) {
                    layer = create(w, h, max(0, display.layerStack), t)
                    if (i < layers.size) layers[i] = layer else layers += layer
                }
                t.setPosition(layer.control, x.toFloat(), y.toFloat())
                draw(layer, p.mat)
            }
            t.apply()
            true
        } catch (t: Throwable) {
            Log.w(TAG, "cannot draw the blur patches as layers, the app's overlay draws them instead: $t")
            failed = true
            clearLocked()
            false
        }
    }

    @Synchronized
    fun clear() = clearLocked()

    private fun clearLocked() {
        layers.forEach(::release)
        layers.clear()
    }

    private fun create(w: Int, h: Int, layerStack: Int, t: SurfaceControl.Transaction): Layer {
        val control = SurfaceControl.Builder()
            .setName("okww-blur")
            .setBufferSize(w, h)
            .setFormat(PixelFormat.RGBA_8888)
            .setOpaque(true)
            .build()
        try {
            setLayerStack.invoke(t, control, layerStack)
            setTrustedOverlay.invoke(t, control, true)
            t.setLayer(control, Int.MAX_VALUE - 1)
            t.setVisibility(control, true)
            return Layer(control, Surface(control), w, h)
        } catch (e: Throwable) {
            control.release()
            throw e
        }
    }

    /** Draws [mat] (BGR/BGRA/gray patch in frame pixels) scaled to the layer. */
    private fun draw(layer: Layer, mat: Mat) {
        val rgba = Mat()
        try {
            val code = when (mat.channels()) {
                1 -> Imgproc.COLOR_GRAY2RGBA
                4 -> Imgproc.COLOR_BGRA2RGBA
                else -> Imgproc.COLOR_BGR2RGBA
            }
            Imgproc.cvtColor(mat, rgba, code)
            val bytes = ByteArray((rgba.total() * 4).toInt())
            rgba.get(0, 0, bytes)
            val bitmap = Bitmap.createBitmap(rgba.cols(), rgba.rows(), Bitmap.Config.ARGB_8888)
            try {
                bitmap.copyPixelsFromBuffer(ByteBuffer.wrap(bytes))
                val canvas = layer.surface.lockCanvas(null)
                try {
                    canvas.drawBitmap(bitmap, null, Rect(0, 0, layer.width, layer.height), paint)
                } finally {
                    layer.surface.unlockCanvasAndPost(canvas)
                }
            } finally {
                bitmap.recycle()
            }
        } finally {
            rgba.release()
        }
    }

    private fun release(layer: Layer) {
        runCatching { SurfaceControl.Transaction().reparent(layer.control, null).apply() }
        runCatching { layer.surface.release() }
        runCatching { layer.control.release() }
    }

    private companion object {
        const val TAG = "BlurLayers"
    }
}
