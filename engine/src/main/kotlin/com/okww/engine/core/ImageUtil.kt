package com.okww.engine.core

import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.MatOfByte
import org.opencv.core.MatOfInt
import org.opencv.core.Point
import org.opencv.core.Rect
import org.opencv.core.Scalar
import org.opencv.core.Size
import org.opencv.imgcodecs.Imgcodecs
import org.opencv.imgproc.Imgproc
import java.io.File
import java.nio.ByteBuffer
import kotlin.math.max
import kotlin.math.min

object ImageUtil {
    /** Wraps a tightly packed RGBA buffer and converts it to a new BGR Mat. */
    fun rgbaToBgr(width: Int, height: Int, rgba: ByteBuffer): Mat {
        val src = Mat(height, width, CvType.CV_8UC4)
        val bytes = ByteArray(width * height * 4)
        rgba.position(0)
        rgba.get(bytes)
        src.put(0, 0, bytes)
        val dst = Mat()
        Imgproc.cvtColor(src, dst, Imgproc.COLOR_RGBA2BGR)
        src.release()
        return dst
    }

    fun decode(bytes: ByteArray): Mat = Imgcodecs.imdecode(MatOfByte(*bytes), Imgcodecs.IMREAD_COLOR)

    fun encodePng(mat: Mat): ByteArray {
        val buf = MatOfByte()
        Imgcodecs.imencode(".png", mat, buf)
        return buf.toArray()
    }

    fun encodeJpeg(mat: Mat, quality: Int = 80): ByteArray {
        val buf = MatOfByte()
        Imgcodecs.imencode(".jpg", mat, buf, MatOfInt(Imgcodecs.IMWRITE_JPEG_QUALITY, quality))
        return buf.toArray()
    }

    fun read(path: String): Mat = Imgcodecs.imread(path, Imgcodecs.IMREAD_COLOR)

    fun write(file: File, mat: Mat): Boolean {
        file.parentFile?.mkdirs()
        return Imgcodecs.imwrite(file.path, mat)
    }

    /** Crop clipped to the frame (returns a view). Empty Mat when fully outside. */
    fun crop(frame: Mat, box: Box): Mat {
        val x1 = max(0, box.x)
        val y1 = max(0, box.y)
        val x2 = min(frame.cols(), box.x + box.width)
        val y2 = min(frame.rows(), box.y + box.height)
        if (x2 <= x1 || y2 <= y1) return Mat()
        // A copy, not a view: an unreleased view pins the whole frame buffer (7.7 MB) until the Java GC finalizes
        // it, which piled up GBs of frames in fast trigger loops. Every caller only reads the crop.
        val view = frame.submat(Rect(x1, y1, x2 - x1, y2 - y1))
        val copy = view.clone()
        view.release()
        return copy
    }

    fun resize(src: Mat, width: Int, height: Int, interpolation: Int = Imgproc.INTER_LINEAR): Mat {
        val dst = Mat()
        Imgproc.resize(src, dst, Size(width.toDouble(), height.toDouble()), 0.0, 0.0, interpolation)
        return dst
    }

    /** ok-script resize_image: downscale only when frameHeight >= 1.5 * targetHeight. */
    fun resizeForTarget(image: Mat, frameHeight: Int, targetHeight: Int): Pair<Mat, Double> {
        if (targetHeight > 0 && frameHeight >= 1.5 * targetHeight) {
            val scale = targetHeight.toDouble() / frameHeight
            val w = max(1, pyRound(image.cols() * scale))
            val h = max(1, pyRound(image.rows() * scale))
            return resize(image, w, h, Imgproc.INTER_AREA) to scale
        }
        return image to 1.0
    }

    fun toGray(src: Mat): Mat {
        if (src.channels() == 1) return src
        val g = Mat()
        Imgproc.cvtColor(src, g, if (src.channels() == 4) Imgproc.COLOR_BGRA2GRAY else Imgproc.COLOR_BGR2GRAY)
        return g
    }

    /** Draws boxes onto a copy of [frame] (debug screenshots). */
    fun drawBoxes(frame: Mat, boxes: List<Pair<Box, Scalar>>): Mat {
        val out = frame.clone()
        for ((b, color) in boxes) {
            Imgproc.rectangle(out, Point(b.x.toDouble(), b.y.toDouble()), Point(b.right.toDouble(), b.bottom.toDouble()), color, 2)
            val label = "${b.name ?: ""} ${"%.2f".format(b.confidence)}"
            Imgproc.putText(out, label, Point(b.x.toDouble(), max(12, b.y - 4).toDouble()), Imgproc.FONT_HERSHEY_SIMPLEX, 0.5, color, 1)
        }
        return out
    }

    val RED = Scalar(0.0, 0.0, 255.0)
    val GREEN = Scalar(0.0, 255.0, 0.0)
    val BLUE = Scalar(255.0, 0.0, 0.0)
}
