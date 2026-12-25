package com.okww.engine.ww.chars

import com.okww.engine.core.Box
import com.okww.engine.core.ColorRange
import com.okww.engine.core.ColorUtil
import com.okww.engine.core.ImageUtil
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.Point
import org.opencv.core.Scalar
import org.opencv.imgproc.Imgproc
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot

// Image helpers shared by the Phoebe / Zani / Zhezhi ports (numpy / cv2 code of their Python methods).

/**
 * Python `calculate_color_percentage_in_masked` (Phoebe, Zani): fraction of pixels of [box] within [targetColor]
 * inside the ring between radius h*[maskR1Ratio] (floor) and h*[maskR2Ratio] (ceil) around the crop centre.
 */
internal fun ringMaskedColorPercentage(
    frame: Mat?, box: Box, targetColor: ColorRange, maskR1Ratio: Double = 0.0, maskR2Ratio: Double = 0.0,
): Double {
    if (frame == null) return 0.0
    val cropped = ImageUtil.crop(frame, box)
    if (cropped.empty()) return 0.0
    val h = cropped.rows()
    val w = cropped.cols()
    val r1 = floor(h * maskR1Ratio).toInt()
    val r2 = ceil(h * maskR2Ratio).toInt()
    if (r2 <= r1) return 0.0
    val center = Point((w / 2).toDouble(), (h / 2).toDouble())
    val ringMask = Mat.zeros(h, w, CvType.CV_8UC1)
    Imgproc.circle(ringMask, center, r2, Scalar(255.0), -1)
    if (r1 > 0) Imgproc.circle(ringMask, center, r1, Scalar(0.0), -1)
    val colorMask = ColorUtil.maskInRange(cropped, targetColor)
    val combined = Mat()
    Core.bitwise_and(colorMask, ringMask, combined)
    val matchCount = Core.countNonZero(combined)
    val totalMaskArea = Core.countNonZero(ringMask)
    ringMask.release(); colorMask.release(); combined.release()
    if (totalMaskArea == 0) return 0.0
    return matchCount.toDouble() / totalMaskArea
}

/** cv2.inRange(box.crop_frame(frame), lower, upper) (Python calculate_forte_num). Null without a frame. */
internal fun cropInRange(frame: Mat?, box: Box, color: ColorRange): Mat? {
    if (frame == null) return null
    val cropped = ImageUtil.crop(frame, box)
    if (cropped.empty()) return null
    return ColorUtil.maskInRange(cropped, color)
}

/** numpy `image[:, left:left + step]` (clipped like a numpy slice). */
internal fun sliceColumns(image: Mat, left: Int, step: Int): Mat {
    val start = left.coerceIn(0, image.cols())
    val end = (left + step).coerceIn(start, image.cols())
    return image.colRange(start, end)
}

/** Result of the column-profile FFT used by `judge_frequncy_and_amplitude`. */
internal data class ForteFft(val valid: Boolean, val frequency: Int, val amplitude: Double, val width: Int)

/**
 * numpy part of Python `judge_frequncy_and_amplitude`: invalid (Python `return 0`) when the slice is empty, narrower
 * than 64 px or not exactly {0, 255}; otherwise the strongest non-DC bin of |fft(column white count - mean)|.
 */
internal fun forteFft(gray: Mat): ForteFft {
    val height = gray.rows()
    val width = gray.cols()
    if (height == 0 || width < 64) return ForteFft(false, 0, 0.0, width)
    // np.array_equal(np.unique(gray), [0, 255]): inRange masks only hold 0/255, so both must be present.
    val white = Core.countNonZero(gray)
    if (white == 0 || white == height * width) return ForteFft(false, 0, 0.0, width)
    val profile = DoubleArray(width)
    for (c in 0 until width) {
        val col = gray.col(c)
        profile[c] = Core.countNonZero(col).toDouble().toFloat().toDouble() // astype(np.float32)
        col.release()
    }
    val mean = profile.average().toFloat()
    for (c in 0 until width) profile[c] = (profile[c].toFloat() - mean).toDouble()
    var amplitude = 0.0
    var frequency = 0
    for (k in 1 until width) {
        var re = 0.0
        var im = 0.0
        for (t in 0 until width) {
            val angle = -2.0 * Math.PI * k * t / width
            re += profile[t] * kotlin.math.cos(angle)
            im += profile[t] * kotlin.math.sin(angle)
        }
        val n = hypot(re, im)
        if (n > amplitude) {
            amplitude = n
            frequency = k
        }
    }
    return ForteFft(true, frequency, amplitude, width)
}

/** Python `isinstance(char, ShoreKeeper)` loop of the `shorekeeper_auto_dodge` helpers (returns None if absent). */
internal fun BaseChar.shorekeeperAutoDodgeFor(): Boolean? {
    for (char in task.chars) {
        if (char is ShoreKeeper) return char.autoDodge(condition = { flying() })
    }
    return null
}
