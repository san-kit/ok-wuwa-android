package com.okww.engine.ww.task

import com.okww.engine.core.Box
import com.okww.engine.core.ColorRange
import com.okww.engine.ww.WWGame
import org.opencv.core.Core
import org.opencv.core.Mat
import org.opencv.core.Scalar
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc

// Colour ranges and frame processors shared by the WW tasks (src/__init__.py, BaseWWTask.py, SkipBaseTask.py).

/** src/__init__.py text_white_color */
val textWhiteColor = ColorRange.rgb(244, 255, 244, 255, 244, 255)
val NOTIFICATION_RED = ColorRange.rgb(150, 255, 0, 100, 0, 150)
val fWhiteColor = ColorRange.rgb(235, 255, 235, 255, 235, 255)
val bookBarColor = ColorRange.rgb(190, 255, 190, 255, 190, 255)
val echoColor = ColorRange.rgb(200, 255, 150, 220, 130, 170)
/** SkipBaseTask.py */
val dialogWhiteColor = ColorRange.rgb(230, 255, 230, 255, 230, 255)
val dialogBlackColor = ColorRange.rgb(0, 15, 0, 15, 0, 15)

const val WIDE_MODE_UI_SCALE = 0.75

/** Degrees (0..360, clockwise because y grows downwards) from box1's centre to box2's centre. */
fun calculateAngleClockwise(box1: Box, box2: Box): Double {
    val (x1, y1) = box1.center()
    val (x2, y2) = box2.center()
    val dx = (x2 - x1).toDouble()
    val dy = (y2 - y1).toDouble()
    var degree = Math.toDegrees(kotlin.math.atan2(dy, dx))
    if (degree < 0) degree += 360.0
    return degree
}

private fun inRangeBgr(image: Mat, lo: Double, hi: Double): Mat {
    val mask = Mat()
    Core.inRange(image, Scalar(lo, lo, lo), Scalar(hi, hi, hi), mask)
    val out = Mat()
    Imgproc.cvtColor(mask, out, Imgproc.COLOR_GRAY2BGR)
    mask.release()
    return out
}

/** Pixels in [0,240] (all channels) -> white, the near-white text -> black. */
fun isolateWhiteTextToBlack(image: Mat): Mat = inRangeBgr(image, 0.0, 240.0)

/** Dimmed CD digits (~137 gray): pixels in [0,120] -> white, brighter text -> black. */
fun isolateDimTextToBlack(image: Mat): Mat = inRangeBgr(image, 0.0, 120.0)

/** All channels in [244,255] -> white, else black (BGR). */
fun convertBw(image: Mat): Mat = WWGame.convertBw(image, 244.0)

/** All channels in [210,255] -> white (BGR). */
fun convertDialogIcon(image: Mat): Mat = WWGame.convertDialogIcon(image)

/** gray > threshold -> 255 (single channel; the matcher converts channels as needed). */
fun binarizeForMatching(image: Mat, threshold: Double = 244.0): Mat = WWGame.binarizeForMatching(image, threshold)

/** Min-channel gray + 9x9 elliptic top-hat (Buling's hexagram strokes). Single channel. */
fun isolateGuaStrokes(image: Mat): Mat {
    val gray: Mat
    if (image.channels() >= 3) {
        val ch = ArrayList<Mat>()
        Core.split(image, ch)
        gray = Mat()
        Core.min(ch[0], ch[1], gray)
        Core.min(gray, ch[2], gray)
        ch.forEach { it.release() }
    } else gray = image
    val kernel = Imgproc.getStructuringElement(Imgproc.MORPH_ELLIPSE, Size(9.0, 9.0))
    val out = Mat()
    Imgproc.morphologyEx(gray, out, Imgproc.MORPH_TOPHAT, kernel)
    return out
}
