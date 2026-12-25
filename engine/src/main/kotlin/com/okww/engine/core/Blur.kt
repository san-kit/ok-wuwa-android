package com.okww.engine.core

import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.Rect
import org.opencv.core.Scalar
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import org.opencv.photo.Photo
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.math.max
import kotlin.math.min

/**
 * Port of ok-script util/blur.py: configured screen areas (the game UID) are covered by patches rebuilt from the
 * surrounding pixels, shown in the app's overlay, so that static text does not burn into OLED panels.
 */
object Blur {
    const val BLUR_ALGORITHM = "Blur"
    const val INPAINT_ALGORITHM = "Inpaint"
    const val DEFAULT_ALGORITHM = INPAINT_ALGORITHM
    const val INPAINT_RADIUS = 5

    /** A patch at frame coordinates; [mat] is BGR and owned by the patch. */
    class Patch(val x: Int, val y: Int, val width: Int, val height: Int, val mat: Mat)

    /** Resolve and clamp configured blur boxes to the current frame (get_blur_rects). */
    fun rects(area: ((Int, Int) -> List<Box>)?, width: Int, height: Int): List<Rect> {
        if (area == null || width <= 0 || height <= 0) return emptyList()
        val boxes = try {
            area(width, height)
        } catch (t: Throwable) {
            Log.w("Blur", "blur_area failed: $t")
            return emptyList()
        }
        val out = ArrayList<Rect>()
        for (b in boxes) {
            val x1 = b.x.coerceIn(0, width)
            val y1 = b.y.coerceIn(0, height)
            val x2 = (b.x + b.width).coerceIn(0, width)
            val y2 = (b.y + b.height).coerceIn(0, height)
            if (x2 > x1 && y2 > y1) out += Rect(x1, y1, x2 - x1, y2 - y1)
        }
        return out
    }

    /** Blur a region heavily enough that small static text is unreadable (blur_region). */
    fun blurRegion(region: Mat): Mat {
        val w = region.cols()
        val h = region.rows()
        val reduced = Mat()
        Imgproc.resize(region, reduced, Size(min(w, 8).toDouble(), min(h, 8).toDouble()), 0.0, 0.0, Imgproc.INTER_AREA)
        val obscured = Mat()
        Imgproc.resize(reduced, obscured, Size(w.toDouble(), h.toDouble()), 0.0, 0.0, Imgproc.INTER_LINEAR)
        val sigma = max(4.0, min(w, h) / 5.0)
        val out = Mat()
        Imgproc.GaussianBlur(obscured, out, Size(0.0, 0.0), sigma, sigma)
        reduced.release(); obscured.release()
        return out
    }

    /** Reconstruct a selected region from nearby pixels using OpenCV inpainting (inpaint_region). */
    fun inpaintRegion(frame: Mat, x: Int, y: Int, width: Int, height: Int): Mat {
        val padding = INPAINT_RADIUS * 2
        val left = max(0, x - padding)
        val top = max(0, y - padding)
        val right = min(frame.cols(), x + width + padding)
        val bottom = min(frame.rows(), y + height + padding)
        val source = frame.submat(top, bottom, left, right)
        val mask = Mat.zeros(source.rows(), source.cols(), CvType.CV_8UC1)
        val hole = mask.submat(y - top, y - top + height, x - left, x - left + width)
        hole.setTo(Scalar(255.0))
        val restored = Mat()
        Photo.inpaint(source, mask, restored, INPAINT_RADIUS.toDouble(), Photo.INPAINT_TELEA)
        val view = restored.submat(y - top, y - top + height, x - left, x - left + width)
        val out = view.clone()
        listOf(view, restored, hole, mask, source).forEach { it.release() }
        return out
    }

    /** make_blur_patches; [ox],[oy] place a cropped [frame] inside the full frame. */
    fun makePatches(frame: Mat, rects: List<Rect>, algorithm: String, ox: Int = 0, oy: Int = 0): List<Patch> =
        rects.map { r ->
            val x = r.x - ox
            val y = r.y - oy
            val patch = if (algorithm == INPAINT_ALGORITHM) inpaintRegion(frame, x, y, r.width, r.height) else {
                val region = frame.submat(y, y + r.height, x, x + r.width)
                blurRegion(region).also { region.release() }
            }
            Patch(r.x, r.y, r.width, r.height, patch)
        }

    /**
     * apply_blur_areas: obscures [rects] of [frame] in place (callers pass their own copy). All patches are built
     * from the untouched frame first, like ok-script, so neighbouring boxes do not inpaint from each other.
     */
    fun apply(frame: Mat, rects: List<Rect>, algorithm: String) {
        if (rects.isEmpty() || frame.empty()) return
        val patches = makePatches(frame, rects, algorithm)
        for (p in patches) {
            val target = frame.submat(p.y, p.y + p.height, p.x, p.x + p.width)
            p.mat.copyTo(target)
            target.release()
            p.mat.release()
        }
    }

    fun patchesChanged(previous: List<Patch>?, current: List<Patch>): Boolean {
        if (previous == null || previous.size != current.size) return true
        for ((old, new) in previous.zip(current)) {
            if (old.x != new.x || old.y != new.y || old.width != new.width || old.height != new.height ||
                old.mat.size() != new.mat.size() || old.mat.channels() != new.mat.channels()
            ) return true
            val diff = Mat()
            Core.absdiff(old.mat, new.mat, diff)
            val meanDiff = Core.mean(diff).`val`.take(diff.channels()).average()
            // fraction of pixels whose difference (mean over the channels, like np.mean(axis=2)) is > 8
            val perPixel = Mat()
            if (diff.channels() == 1) diff.convertTo(perPixel, CvType.CV_32F) else {
                val f = Mat()
                diff.convertTo(f, CvType.CV_32F)
                val weights = Mat(1, diff.channels(), CvType.CV_32F)
                weights.put(0, 0, FloatArray(diff.channels()) { 1f / diff.channels() })
                Core.transform(f, perPixel, weights)
                f.release(); weights.release()
            }
            val changed = Mat()
            Core.compare(perPixel, Scalar(8.0), changed, Core.CMP_GT)
            val fraction = Core.countNonZero(changed).toDouble() / max(1, changed.rows() * changed.cols())
            listOf(diff, perPixel, changed).forEach { it.release() }
            if (meanDiff > 3.0 || fraction > 0.1) return true
        }
        return false
    }
}

/**
 * Port of ok-script BlurOverlayProcessor: builds the overlay patches off the task thread at the configured rate.
 * Frames are fed by the executor (only the area around the blur boxes is copied, the frame itself is released by the
 * executor on the next capture).
 */
class BlurOverlayProcessor(
    private val area: (Int, Int) -> List<Box>,
    private val enabled: () -> Boolean,
    private val algorithm: () -> String,
    private val interval: () -> Double,
    private val emitPatches: (frameWidth: Int, frameHeight: Int, patches: List<Blur.Patch>) -> Unit,
    private val clearPatches: () -> Unit,
) {
    private class Job(val crop: Mat, val ox: Int, val oy: Int, val rects: List<Rect>, val width: Int, val height: Int)

    @Volatile
    var visible = false
        private set
    private var lastSubmitted = 0L
    private var lastPatches: List<Blur.Patch>? = null
    private var overlayActive = false
    private val lock = Any()
    private val queue = ArrayBlockingQueue<Job>(1)

    @Volatile
    private var running = true
    private val thread = Thread(::worker, "BlurOverlay").apply { isDaemon = true; start() }

    fun nextFrame(frame: Mat) {
        if (!enabled() || !visible) {
            clearOverlay()
            return
        }
        val now = System.nanoTime()
        if ((now - lastSubmitted) / 1e9 < max(0.0, interval())) return
        lastSubmitted = now
        val rects = Blur.rects(area, frame.cols(), frame.rows())
        if (rects.isEmpty()) return
        // union of the boxes plus the inpaint padding, clamped like inpaint_region does
        val pad = Blur.INPAINT_RADIUS * 2
        val x1 = max(0, rects.minOf { it.x } - pad)
        val y1 = max(0, rects.minOf { it.y } - pad)
        val x2 = min(frame.cols(), rects.maxOf { it.x + it.width } + pad)
        val y2 = min(frame.rows(), rects.maxOf { it.y + it.height } + pad)
        val view = frame.submat(y1, y2, x1, x2)
        val job = Job(view.clone(), x1, y1, rects, frame.cols(), frame.rows())
        view.release()
        queue.poll()?.crop?.release()
        if (!queue.offer(job)) job.crop.release()
    }

    fun setVisible(visible: Boolean) {
        if (this.visible == visible) return
        this.visible = visible
        clearOverlay()
    }

    /** Clears the overlay at once (e.g. the option was switched off). */
    fun refresh() {
        if (!enabled()) clearOverlay()
    }

    private fun active() = enabled() && visible

    private fun clearOverlay() = synchronized(lock) {
        if (overlayActive) clearPatches()
        overlayActive = false
        lastPatches?.forEach { it.mat.release() }
        lastPatches = null
        lastSubmitted = 0
    }

    private fun worker() {
        while (running) {
            val job = try {
                queue.poll(200, TimeUnit.MILLISECONDS)
            } catch (_: InterruptedException) {
                return
            } ?: continue
            try {
                if (!active()) {
                    clearOverlay()
                    continue
                }
                val patches = Blur.makePatches(job.crop, job.rects, algorithm(), job.ox, job.oy)
                synchronized(lock) {
                    if (patches.isEmpty()) {
                        clearOverlay()
                    } else if (Blur.patchesChanged(lastPatches, patches)) {
                        if (!active()) {
                            patches.forEach { it.mat.release() }
                            clearOverlay()
                        } else {
                            emitPatches(job.width, job.height, patches)
                            lastPatches?.forEach { it.mat.release() }
                            lastPatches = patches
                            overlayActive = true
                        }
                    } else patches.forEach { it.mat.release() }
                }
            } catch (t: Throwable) {
                Log.w("Blur", "blur overlay processing failed: $t")
            } finally {
                job.crop.release()
            }
        }
    }

    fun close() {
        running = false
        thread.interrupt()
    }
}
