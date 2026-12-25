package com.okww.engine.ww.combat

import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.imgproc.Imgproc
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.min

/** ring band radius as a fraction of the con box height */
const val CON_RING_INNER_RATIO = 0.35119
const val CON_RING_OUTER_RATIO = 0.42261
/** 5 degrees per bin */
const val CON_ANGLE_BINS = 72
const val CON_HUE_TOLERANCE = 8
/** filled arc ~130-160; the empty grey track is ~40-65 */
const val CON_MIN_SATURATION = 100
/** filled arc ~215-235; the empty track is ~120-170 */
const val CON_MIN_VALUE = 170
const val CON_MIN_PIXELS_PER_BIN = 3

/**
 * MOBILE-HUD: concerto ring measurement of BaseCombatTask (PC HUD ring around the skill bar centre).
 * The ring is a coloured arc on a grey track; the value is the share of angle bins covered by element-coloured
 * pixels (single-bin gaps from tick marks are bridged).
 */
object ConArc {
    /** OpenCV hue (0-179) per element: centre of each con colour range. */
    val conHues: List<Int> by lazy {
        conColors.map { c ->
            val px = Mat(1, 1, CvType.CV_8UC3)
            px.put(0, 0, byteArrayOf(
                ((c.b.first + c.b.last) / 2).toByte(), ((c.g.first + c.g.last) / 2).toByte(), ((c.r.first + c.r.last) / 2).toByte()
            ))
            val hsv = Mat()
            Imgproc.cvtColor(px, hsv, Imgproc.COLOR_BGR2HSV)
            val h = hsv.get(0, 0)[0].toInt()
            px.release(); hsv.release()
            h
        }
    }

    /** Fraction (0..1) of the ring covered by its element colour; 1 only when fully covered. */
    fun measureConArc(image: Mat?, ringIndex: Int): Double {
        if (image == null || image.empty() || ringIndex < 0) return 0.0
        val h = image.rows()
        val w = image.cols()
        val centerY = (h - 1) / 2.0
        val centerX = (w - 1) / 2.0
        val hsv = Mat()
        Imgproc.cvtColor(image, hsv, Imgproc.COLOR_BGR2HSV)
        val data = ByteArray(h * w * 3)
        val cont = if (hsv.isContinuous) hsv else hsv.clone()
        cont.get(0, 0, data)
        hsv.release()
        val targetHue = conHues[ringIndex]
        val binSize = 360.0 / CON_ANGLE_BINS
        val counts = IntArray(CON_ANGLE_BINS)
        val inner = h * CON_RING_INNER_RATIO
        val outer = h * CON_RING_OUTER_RATIO + 1
        for (y in 0 until h) for (x in 0 until w) {
            val distance = hypot(y - centerY, x - centerX)
            if (distance < inner || distance > outer) continue
            val o = (y * w + x) * 3
            val hue = data[o].toInt() and 0xff
            val sat = data[o + 1].toInt() and 0xff
            val v = data[o + 2].toInt() and 0xff
            var hueDiff = abs(hue - targetHue)
            hueDiff = min(hueDiff, 180 - hueDiff)
            if (hueDiff > CON_HUE_TOLERANCE || sat < CON_MIN_SATURATION || v < CON_MIN_VALUE) continue
            val angle = (Math.toDegrees(atan2(x - centerX, centerY - y)) + 360) % 360
            counts[(angle / binSize).toInt() % CON_ANGLE_BINS]++
        }
        val covered = BooleanArray(CON_ANGLE_BINS) { counts[it] >= CON_MIN_PIXELS_PER_BIN }
        if (covered.all { it }) return 1.0
        if (covered.none { it }) return 0.0
        // Bridge single-bin gaps left by the white tick marks crossing the ring.
        val bridged = covered.copyOf()
        for (i in 0 until CON_ANGLE_BINS) {
            val prev = covered[(i - 1 + CON_ANGLE_BINS) % CON_ANGLE_BINS]
            val next = covered[(i + 1) % CON_ANGLE_BINS]
            if (!covered[i] && prev && next) bridged[i] = true
        }
        if (bridged.all { it }) return 1.0
        return min(bridged.count { it }.toDouble() / CON_ANGLE_BINS, 0.99)
    }
}
