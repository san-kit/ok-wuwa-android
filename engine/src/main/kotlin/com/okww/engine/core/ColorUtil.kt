package com.okww.engine.core

import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.MatOfPoint
import org.opencv.core.Rect
import org.opencv.core.Scalar
import org.opencv.imgproc.Imgproc
import kotlin.math.sqrt

/** Inclusive RGB color range, like ok-script's {'r': (lo,hi), 'g': (lo,hi), 'b': (lo,hi)}. */
data class ColorRange(val r: IntRange, val g: IntRange, val b: IntRange) {
    /** BGR lower bound for inRange. */
    val lower get() = Scalar(b.first.toDouble(), g.first.toDouble(), r.first.toDouble())
    val upper get() = Scalar(b.last.toDouble(), g.last.toDouble(), r.last.toDouble())

    companion object {
        fun rgb(rLo: Int, rHi: Int, gLo: Int, gHi: Int, bLo: Int, bHi: Int) =
            ColorRange(rLo..rHi, gLo..gHi, bLo..bHi)
    }
}

object ColorUtil {
    /** Mask (CV_8U, 255 in range) of [image] (BGR) within [range]. */
    fun maskInRange(image: Mat, range: ColorRange): Mat {
        val mask = Mat()
        if (image.channels() == 1) {
            Core.inRange(image, Scalar(range.r.first.toDouble()), Scalar(range.r.last.toDouble()), mask)
        } else {
            Core.inRange(bgr(image), range.lower, range.upper, mask)
        }
        return mask
    }

    /** Drop alpha if present. */
    fun bgr(image: Mat): Mat = if (image.channels() == 4) Mat().also { Imgproc.cvtColor(image, it, Imgproc.COLOR_BGRA2BGR) } else image

    /** Fraction (0..1) of pixels of [box] within [range]. Out of bound box => 0. */
    fun calculateColorPercentage(image: Mat, range: ColorRange, box: Box? = null): Double {
        val crop: Mat = if (box != null) {
            if (box.x >= 0 && box.y >= 0 && box.x + box.width <= image.cols() && box.y + box.height <= image.rows() &&
                box.width > 0 && box.height > 0
            ) image.submat(Rect(box.x, box.y, box.width, box.height)) else return 0.0
        } else image
        val mask = maskInRange(crop, range)
        val count = Core.countNonZero(mask)
        mask.release()
        val total = crop.cols().toDouble() * crop.rows()
        if (crop !== image) crop.release()
        return if (total <= 0) 0.0 else count / total
    }

    fun findColorRectangles(
        image: Mat, range: ColorRange, minWidth: Int, minHeight: Int, maxWidth: Int = -1, maxHeight: Int = -1,
        threshold: Double = 0.95, box: Box? = null,
    ): List<Box> {
        var ox = 0
        var oy = 0
        val crop = if (box != null) {
            val x1 = box.x.coerceIn(0, image.cols())
            val y1 = box.y.coerceIn(0, image.rows())
            val x2 = (box.x + box.width).coerceIn(0, image.cols())
            val y2 = (box.y + box.height).coerceIn(0, image.rows())
            if (x2 <= x1 || y2 <= y1) return emptyList()
            ox = x1; oy = y1
            image.submat(Rect(x1, y1, x2 - x1, y2 - y1))
        } else image
        val mask = maskInRange(crop, range)
        val contours = ArrayList<MatOfPoint>()
        val hierarchy = Mat()
        val work = mask.clone()
        Imgproc.findContours(work, contours, hierarchy, Imgproc.RETR_LIST, Imgproc.CHAIN_APPROX_SIMPLE)
        work.release()
        val result = ArrayList<Box>()
        for (c in contours) {
            val r = Imgproc.boundingRect(c)
            if (r.width < minWidth || r.height < minHeight) continue
            if (maxHeight != -1 && r.height > maxHeight) continue
            if (maxWidth != -1 && r.width > maxWidth) continue
            val sub = mask.submat(r)
            val percent = Core.countNonZero(sub).toDouble() / (r.width * r.height)
            sub.release()
            if (percent >= threshold) result += Box(r.x + ox, r.y + oy, r.width, r.height, percent)
        }
        contours.forEach { it.release() }
        mask.release(); hierarchy.release()
        if (crop !== image) crop.release()
        return result
    }

    /** inRange(image, [lw,lw,lw], [255,255,255]). */
    fun maskWhite(image: Mat, lowerWhite: Int = 255): Mat {
        val mask = Mat()
        if (image.channels() == 1) Core.inRange(image, Scalar(lowerWhite.toDouble()), Scalar(255.0), mask)
        else Core.inRange(bgr(image), Scalar(lowerWhite.toDouble(), lowerWhite.toDouble(), lowerWhite.toDouble()), Scalar(255.0, 255.0, 255.0), mask)
        return mask
    }

    /** Pixels within [lower,upper] (BGR) become 255, converted back to a 3-channel BGR image (ok-ww convert_bw style). */
    fun inRangeToBgr(image: Mat, lower: Scalar, upper: Scalar): Mat {
        val mask = Mat()
        Core.inRange(bgr(image), lower, upper, mask)
        val out = Mat()
        Imgproc.cvtColor(mask, out, Imgproc.COLOR_GRAY2BGR)
        mask.release()
        return out
    }

    fun isPureBlack(frame: Mat): Boolean {
        val gray = Mat()
        if (frame.channels() == 1) frame.copyTo(gray) else Imgproc.cvtColor(bgr(frame), gray, Imgproc.COLOR_BGR2GRAY)
        // any channel non-zero => not black: use max over channels
        val chans = ArrayList<Mat>()
        Core.split(frame, chans)
        val nonZero = chans.any { Core.countNonZero(it) > 0 }
        chans.forEach { it.release() }; gray.release()
        return !nonZero
    }

    /** Hasler–Süsstrunk colorfulness / 100 (ok-script calculate_colorfulness). */
    fun colorfulness(image: Mat, box: Box? = null): Double {
        val img = if (box != null) image.submat(Rect(box.x, box.y, box.width, box.height)) else image
        val f = Mat()
        bgr(img).convertTo(f, CvType.CV_32F)
        val ch = ArrayList<Mat>()
        Core.split(f, ch)
        val (b, g, r) = Triple(ch[0], ch[1], ch[2])
        val rg = Mat(); Core.absdiff(r, g, rg)
        val yb = Mat(); val half = Mat(); Core.add(r, g, half); Core.multiply(half, Scalar(0.5), half); Core.absdiff(half, b, yb)
        val mRg = org.opencv.core.MatOfDouble(); val sRg = org.opencv.core.MatOfDouble()
        val mYb = org.opencv.core.MatOfDouble(); val sYb = org.opencv.core.MatOfDouble()
        Core.meanStdDev(rg, mRg, sRg); Core.meanStdDev(yb, mYb, sYb)
        val stdRoot = sqrt(sRg.get(0, 0)[0] * sRg.get(0, 0)[0] + sYb.get(0, 0)[0] * sYb.get(0, 0)[0])
        val meanRoot = sqrt(mRg.get(0, 0)[0] * mRg.get(0, 0)[0] + mYb.get(0, 0)[0] * mYb.get(0, 0)[0])
        listOf(f, rg, yb, half, b, g, r, mRg, sRg, mYb, sYb).forEach { it.release() }
        if (img !== image) img.release()
        return (stdRoot + 0.3 * meanRoot) / 100.0
    }

    /** Mean HSV saturation / 255. */
    fun saturation(image: Mat, box: Box? = null): Double {
        val img = if (box != null && box.x >= 0 && box.y >= 0 && box.right <= image.cols() && box.bottom <= image.rows())
            image.submat(Rect(box.x, box.y, box.width, box.height)) else image
        val hsv = Mat()
        Imgproc.cvtColor(bgr(img), hsv, Imgproc.COLOR_BGR2HSV)
        val m = Core.mean(hsv)
        hsv.release()
        if (img !== image) img.release()
        return m.`val`[1] / 255.0
    }
}
