package com.okww.engine.yolo

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.Scalar
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import java.nio.FloatBuffer
import kotlin.math.max
import kotlin.math.min
import kotlin.math.round

data class Detection(
    val x: Int,
    val y: Int,
    val width: Int,
    val height: Int,
    val confidence: Float,
    val classId: Int,
    val name: String,
)

/**
 * Port of OnnxYolo8Detect.py (YOLOv8, output [1, 4+nc, N]). Boxes are in original image coordinates.
 * Thread-safe (per-call state only).
 *
 * @param inputSize square letterbox size; defaults to the model's static input size (640 if dynamic).
 */
class YoloDetector(
    private val env: OrtEnvironment,
    model: ByteArray,
    inputSize: Int = 0,
    private val labels: List<String> = listOf("echo"),
    private val iouThreshold: Float = 0.45f,
    intraOpThreads: Int = 4,
) : AutoCloseable {
    private val session: OrtSession
    private val inputName: String
    private val size: Int

    init {
        val so = OrtSession.SessionOptions().apply {
            setIntraOpNumThreads(intraOpThreads)
            runCatching { addConfigEntry("session.intra_op.allow_spinning", "0") }
        }
        session = env.createSession(model, so)
        inputName = session.inputNames.first()
        val shape = (session.inputInfo[inputName]!!.info as ai.onnxruntime.TensorInfo).shape
        val modelSize = if (shape.size == 4 && shape[2] > 0) shape[2].toInt() else 640
        size = if (inputSize > 0) inputSize else modelSize
    }

    override fun close() = session.close()

    fun detect(bgr: Mat, threshold: Float = 0.5f, label: Int = -1): List<Detection> {
        val h = bgr.rows()
        val w = bgr.cols()

        // --- letterbox (RGB, pad 114) ---
        val rgb = Mat()
        Imgproc.cvtColor(bgr, rgb, Imgproc.COLOR_BGR2RGB)
        val r = min(size.toDouble() / h, size.toDouble() / w)
        val nw = round(w * r).toInt()
        val nh = round(h * r).toInt()
        val dw = (size - nw) / 2.0
        val dh = (size - nh) / 2.0
        val resized = if (nw != w || nh != h) Mat().also { Imgproc.resize(rgb, it, Size(nw.toDouble(), nh.toDouble()), 0.0, 0.0, Imgproc.INTER_LINEAR) } else rgb
        val top = round(dh - 0.1).toInt()
        val bottom = round(dh + 0.1).toInt()
        val left = round(dw - 0.1).toInt()
        val right = round(dw + 0.1).toInt()
        val boxed = Mat()
        Core.copyMakeBorder(resized, boxed, top, bottom, left, right, Core.BORDER_CONSTANT, Scalar(114.0, 114.0, 114.0))
        if (resized !== rgb) resized.release()
        rgb.release()

        val bh = boxed.rows()
        val bw = boxed.cols()
        val bytes = ByteArray(bh * bw * 3)
        boxed.get(0, 0, bytes)
        boxed.release()
        val plane = bh * bw
        val input = FloatArray(3 * plane)
        var p = 0
        for (i in 0 until plane) {
            input[i] = (bytes[p].toInt() and 0xFF) / 255f
            input[plane + i] = (bytes[p + 1].toInt() and 0xFF) / 255f
            input[2 * plane + i] = (bytes[p + 2].toInt() and 0xFF) / 255f
            p += 3
        }

        // --- inference ---
        var out = FloatArray(0)
        var d1 = 0
        var d2 = 0
        OnnxTensor.createTensor(env, FloatBuffer.wrap(input), longArrayOf(1, 3, bh.toLong(), bw.toLong())).use { t ->
            session.run(mapOf(inputName to t)).use { res ->
                val ot = res[0] as OnnxTensor
                val shape = ot.info.shape // [1, 4+nc, N] (or [1, N, 4+nc])
                d1 = shape[1].toInt(); d2 = shape[2].toInt()
                out = FloatArray(d1 * d2)
                ot.floatBuffer.get(out)
            }
        }
        val channelsFirst = d1 <= d2
        val attrs = if (channelsFirst) d1 else d2
        val rows = if (channelsFirst) d2 else d1
        fun at(row: Int, a: Int): Float = if (channelsFirst) out[a * rows + row] else out[row * attrs + a]

        // Python: gain = min(tw/orig_h, th/orig_w); identical to the proper letterbox gain for square input.
        val gain = r.toFloat()
        val boxes = ArrayList<IntArray>()
        val scores = ArrayList<Float>()
        val classIds = ArrayList<Int>()
        for (i in 0 until rows) {
            var best = -1
            var bs = -Float.MAX_VALUE
            for (c in 4 until attrs) {
                val s = at(i, c)
                if (s > bs) { bs = s; best = c - 4 }
            }
            if (bs >= threshold && (label == -1 || label == best)) {
                val x = at(i, 0) - left
                val y = at(i, 1) - top
                val bwid = at(i, 2)
                val bhei = at(i, 3)
                boxes.add(intArrayOf(((x - bwid / 2) / gain).toInt(), ((y - bhei / 2) / gain).toInt(), (bwid / gain).toInt(), (bhei / gain).toInt()))
                scores.add(bs)
                classIds.add(best)
            }
        }
        val keep = nms(boxes, scores, threshold, iouThreshold)
        val result = keep.map { i ->
            val b = boxes[i]
            Detection(b[0], b[1], b[2], b[3], scores[i], classIds[i], labels.getOrElse(classIds[i]) { "unknown" })
        }
        return sortBoxes(result)
    }

    /** nms.py (cv2.dnn.NMSBoxes semantics). */
    private fun nms(boxes: List<IntArray>, scores: List<Float>, scoreThr: Float, nmsThr: Float): List<Int> {
        val order = scores.indices.filter { scores[it] > scoreThr }.sortedByDescending { scores[it] } // stable
        val kept = ArrayList<Int>()
        for (i in order) {
            val a = boxes[i]
            var suppress = false
            for (k in kept) {
                val b = boxes[k]
                val iw = min(a[0] + a[2], b[0] + b[2]) - max(a[0], b[0])
                val ih = min(a[1] + a[3], b[1] + b[3]) - max(a[1], b[1])
                val empty = iw <= 0 || ih <= 0 || a[2] <= 0 || a[3] <= 0 || b[2] <= 0 || b[3] <= 0
                val inter = if (empty) 0.0 else (iw.toLong() * ih).toDouble()
                val total = a[2].toLong() * a[3] + b[2].toLong() * b[3]
                val distance = if (total <= 0) 0.0 else 1.0 - inter / (total - inter)
                val overlap = 1f - distance.toFloat()
                if (overlap > nmsThr) { suppress = true; break }
            }
            if (!suppress) kept.add(i)
        }
        return kept
    }

    /** ok.feature.Box.sort_boxes (top->bottom, left->right; intersecting boxes compare by x first). */
    private fun sortBoxes(list: List<Detection>): List<Detection> {
        fun intersect(a: Detection, b: Detection) =
            a.x < b.x + b.width && b.x < a.x + a.width && a.y < b.y + b.height && b.y < a.y + a.height
        // comparator is not transitive for overlapping boxes: use a stable insertion sort (never throws)
        val cmp = Comparator<Detection> { a, b ->
            var c = if (intersect(a, b)) {
                var d = a.x - b.x
                if (d == 0) d = a.y - b.y
                d
            } else {
                var d = a.y - b.y
                if (d == 0) d = a.x - b.x
                d
            }
            if (c == 0) c = (a.confidence * 1000 - b.confidence * 1000).toInt()
            if (c == 0) c = a.name.compareTo(b.name)
            c
        }
        val out = ArrayList<Detection>(list.size)
        for (d in list) {
            var i = out.size
            while (i > 0 && cmp.compare(out[i - 1], d) > 0) i--
            out.add(i, d)
        }
        return out
    }
}
