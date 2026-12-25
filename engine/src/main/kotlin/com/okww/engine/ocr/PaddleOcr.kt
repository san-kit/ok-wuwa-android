package com.okww.engine.ocr

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.MatOfPoint
import org.opencv.core.MatOfPoint2f
import org.opencv.core.Point
import org.opencv.core.Rect
import org.opencv.core.RotatedRect
import org.opencv.core.Scalar
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import java.nio.FloatBuffer
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.round
import kotlin.math.sqrt

/** Tunables. Defaults are the values the onnxocr code actually uses (not the values in inference.yml). */
data class OcrOptions(
    /** Results (det+rec mode) with confidence below this are dropped, like TextSystem.drop_score. */
    val dropScore: Float = 0.5f,
    val detLimitSideLen: Int = 960,
    /** "max" | "min" | "resize_long" */
    val detLimitType: String = "max",
    /** DB binarization threshold. */
    val thresh: Float = 0.3f,
    val boxThresh: Float = 0.5f,
    val unclipRatio: Float = 1.6f,
    val maxCandidates: Int = 1000,
    val minSize: Int = 3,
    /** Recognition batch size (rec_batch_num). */
    val recBatch: Int = 6,
    /** rec_image_shape = 3, 48, 320 */
    val recImgH: Int = 48,
    val recImgW: Int = 320,
    /** ORT intra-op threads. */
    val intraOpThreads: Int = 4,
    /** Optional safety cap for the padded rec width (0 = unlimited like onnxocr). */
    val maxSideLen: Int = 0,
    /** Append ' ' as last class (use_space_char=True). */
    val useSpaceChar: Boolean = true,
)

data class Pt(val x: Float, val y: Float)

/** Text quad, order tl, tr, br, bl, in image pixel coordinates. */
data class Quad(val p0: Pt, val p1: Pt, val p2: Pt, val p3: Pt) {
    val points: List<Pt> get() = listOf(p0, p1, p2, p3)
}

data class OcrLine(
    val text: String,
    val confidence: Float,
    val x: Int,
    val y: Int,
    val width: Int,
    val height: Int,
    val quad: Quad,
)

data class RecResult(val text: String, val confidence: Float)

/**
 * Port of onnxocr (PP-OCRv6 small) det + rec pipeline.
 *
 * Unclip: for the 4-point minAreaRect the Clipper round-join offset by d = area*ratio/perimeter followed by
 * minAreaRect is exactly the rectangle grown by d on every side, so that is computed directly (no Clipper needed).
 *
 * Thread safety: OrtSession.run is thread-safe and all per-call state is local, so a single instance may be
 * used from several threads (ORT intra-op pool is shared).
 */
class PaddleOcr(
    private val env: OrtEnvironment,
    detModel: ByteArray,
    recModel: ByteArray,
    dictLines: List<String>,
    private val options: OcrOptions = OcrOptions(),
) : AutoCloseable {

    private val detSession: OrtSession
    private val recSession: OrtSession
    private val detInput: String
    private val recInput: String
    private val charset: Array<String>

    init {
        fun opts() = OrtSession.SessionOptions().apply {
            setIntraOpNumThreads(options.intraOpThreads)
            setInterOpNumThreads(1)
            runCatching { addConfigEntry("session.intra_op.allow_spinning", "0") }
            // Input shapes change on every call (text line widths, det sizes): the default BFC arena keeps the
            // high-water mark of every shape forever (~1 GB after a while) and memory patterns are cached per
            // shape. Plain malloc/free returns the buffers after each run; the cost is negligible next to inference.
            setCPUArenaAllocator(false)
            setMemoryPatternOptimization(false)
        }
        detSession = env.createSession(detModel, opts())
        recSession = env.createSession(recModel, opts())
        detInput = detSession.inputNames.first()
        recInput = recSession.inputNames.first()
        // ["blank"] + dict (+ " ")
        val list = ArrayList<String>(dictLines.size + 2)
        list.add("")
        for (l in dictLines) list.add(l.trimEnd('\n', '\r'))
        if (options.useSpaceChar) list.add(" ")
        charset = list.toTypedArray()
    }

    override fun close() {
        detSession.close()
        recSession.close()
    }

    // ------------------------------------------------------------------ public API

    fun ocr(bgr: Mat): List<OcrLine> {
        val boxes = detect(bgr)
        if (boxes.isEmpty()) return emptyList()
        val sorted = sortedBoxes(boxes)
        val crops = sorted.map { cropQuad(bgr, it) }
        try {
            val recs = recognize(crops)
            val out = ArrayList<OcrLine>()
            for (i in sorted.indices) {
                val q = sorted[i]
                val r = recs[i]
                if (r.confidence >= options.dropScore) {
                    val w = Math.round(q.p2.x - q.p0.x)
                    val h = Math.round(q.p2.y - q.p0.y)
                    out.add(OcrLine(r.text, r.confidence, q.p0.x.toInt(), q.p0.y.toInt(), w, h, q))
                }
            }
            return out
        } finally {
            crops.forEach { it.release() }
        }
    }

    /** Detection only (boxes are filtered/clipped/ordered as onnxocr's TextDetector, not yet sorted). */
    fun detect(bgr: Mat): List<Quad> {
        val srcH0 = bgr.rows()
        val srcW0 = bgr.cols()
        var img = bgr
        var padded: Mat? = null
        if (srcH0 + srcW0 < 64) {
            padded = Mat.zeros(max(32, srcH0), max(32, srcW0), bgr.type())
            bgr.copyTo(padded.submat(0, srcH0, 0, srcW0))
            img = padded
        }
        val h = img.rows()
        val w = img.cols()
        val (rh, rw) = detTargetSize(h, w)
        val resized = Mat()
        Imgproc.resize(img, resized, Size(rw.toDouble(), rh.toDouble()))
        val input = normalizeDet(resized)
        resized.release()
        padded?.release()

        val pred = FloatArray(rh * rw)
        OnnxTensor.createTensor(env, FloatBuffer.wrap(input), longArrayOf(1, 3, rh.toLong(), rw.toLong())).use { t ->
            detSession.run(mapOf(detInput to t)).use { res ->
                (res[0] as OnnxTensor).floatBuffer.get(pred)
            }
        }
        // NB: DB postprocess maps to the (possibly padded) source size h,w; filter uses original image shape.
        val raw = dbPostprocess(pred, rh, rw, w, h)
        return filterDetRes(raw, srcH0, srcW0)
    }

    /** Recognition on single-line crops (BGR). Not filtered by dropScore. */
    fun recognize(crops: List<Mat>): List<RecResult> {
        val n = crops.size
        val result = arrayOfNulls<RecResult>(n)
        if (n == 0) return emptyList()
        val ratios = DoubleArray(n) { crops[it].cols() / crops[it].rows().toDouble() }
        val order = (0 until n).sortedBy { ratios[it] } // stable
        val imgH = options.recImgH
        val imgW = options.recImgW
        var beg = 0
        while (beg < n) {
            val end = min(n, beg + options.recBatch)
            val idxs = order.subList(beg, end)
            var maxRatio = imgW.toDouble() / imgH
            for (i in idxs) maxRatio = max(maxRatio, ratios[i])
            var width = (imgH * maxRatio).toInt()
            if (options.maxSideLen > 0) width = min(width, options.maxSideLen)
            val b = idxs.size
            val batch = FloatArray(b * 3 * imgH * width) // zero padded
            for ((slot, ci) in idxs.withIndex()) {
                resizeNormInto(crops[ci], batch, slot, imgH, width)
            }
            var classes = 0
            var steps = 0
            var probs: FloatArray
            OnnxTensor.createTensor(env, FloatBuffer.wrap(batch), longArrayOf(b.toLong(), 3, imgH.toLong(), width.toLong())).use { t ->
                recSession.run(mapOf(recInput to t)).use { res ->
                    val ot = res[0] as OnnxTensor
                    val shape = ot.info.shape
                    steps = shape[1].toInt()
                    classes = shape[2].toInt()
                    // getFloatBuffer() already returns a heap copy; use its array instead of copying it again
                    // (a wide batch is 100+ MB: 6 x steps x 18k classes).
                    val fb = ot.floatBuffer
                    val size = b * steps * classes
                    probs = if (fb.hasArray() && fb.arrayOffset() == 0 && fb.array().size == size) fb.array()
                    else FloatArray(size).also { fb.get(it) }
                }
            }
            for ((slot, ci) in idxs.withIndex()) {
                result[ci] = ctcDecode(probs, slot * steps * classes, steps, classes)
            }
            beg = end
        }
        return result.map { it!! }
    }

    // ------------------------------------------------------------------ detection internals

    private fun detTargetSize(h: Int, w: Int): Pair<Int, Int> {
        val limit = options.detLimitSideLen.toDouble()
        val ratio: Double = when (options.detLimitType) {
            "max" -> if (max(h, w) > limit) (if (h > w) limit / h else limit / w) else 1.0
            "min" -> if (min(h, w) < limit) (if (h < w) limit / h else limit / w) else 1.0
            "resize_long" -> limit / max(h, w)
            else -> throw IllegalArgumentException("unsupported detLimitType ${options.detLimitType}")
        }
        val rh = (h * ratio).toInt()
        val rw = (w * ratio).toInt()
        // python round() = banker's rounding = Math.rint
        return max((round(rh / 32.0) * 32).toInt(), 32) to max((round(rw / 32.0) * 32).toInt(), 32)
    }

    private val detMean = floatArrayOf(0.485f, 0.456f, 0.406f)
    private val detStd = floatArrayOf(0.229f, 0.224f, 0.225f)
    private val detLut: Array<FloatArray> by lazy {
        val scale = 1f / 255f
        Array(3) { c -> FloatArray(256) { v -> (v.toFloat() * scale - detMean[c]) / detStd[c] } }
    }

    /** BGR uint8 HWC -> normalized float32 CHW, channel order as stored (BGR), mean/std applied to ch 0,1,2. */
    private fun normalizeDet(m: Mat): FloatArray {
        val h = m.rows()
        val w = m.cols()
        val bytes = ByteArray(h * w * 3)
        m.get(0, 0, bytes)
        val plane = h * w
        val out = FloatArray(3 * plane)
        val l0 = detLut[0]; val l1 = detLut[1]; val l2 = detLut[2]
        var p = 0
        for (i in 0 until plane) {
            out[i] = l0[bytes[p].toInt() and 0xFF]
            out[plane + i] = l1[bytes[p + 1].toInt() and 0xFF]
            out[2 * plane + i] = l2[bytes[p + 2].toInt() and 0xFF]
            p += 3
        }
        return out
    }

    private class MiniBox(val pts: Array<DoubleArray>, val sside: Double)

    private fun miniBoxes(rect: RotatedRect): MiniBox {
        val m = Mat()
        Imgproc.boxPoints(rect, m)
        val buf = FloatArray(8)
        m.get(0, 0, buf)
        m.release()
        val pts = Array(4) { doubleArrayOf(buf[it * 2].toDouble(), buf[it * 2 + 1].toDouble()) }
        val s = pts.sortedBy { it[0] } // stable like python sorted
        val i1: Int; val i4: Int; val i2: Int; val i3: Int
        if (s[1][1] > s[0][1]) { i1 = 0; i4 = 1 } else { i1 = 1; i4 = 0 }
        if (s[3][1] > s[2][1]) { i2 = 2; i3 = 3 } else { i2 = 3; i3 = 2 }
        return MiniBox(arrayOf(s[i1], s[i2], s[i3], s[i4]), min(rect.size.width, rect.size.height))
    }

    private fun minAreaRect(pts: Array<DoubleArray>): RotatedRect {
        val m = MatOfPoint2f(*Array(pts.size) { Point(pts[it][0], pts[it][1]) })
        val r = Imgproc.minAreaRect(m)
        m.release()
        return r
    }

    /** DBPostProcess.boxes_from_bitmap (box_type quad, score_mode fast, no dilation). Returns int-rounded boxes. */
    private fun dbPostprocess(pred: FloatArray, height: Int, width: Int, destW: Int, destH: Int): List<Array<DoubleArray>> {
        val predMat = Mat(height, width, CvType.CV_32F)
        predMat.put(0, 0, pred)
        val bin = Mat()
        Imgproc.threshold(predMat, bin, options.thresh.toDouble(), 255.0, Imgproc.THRESH_BINARY)
        val bin8 = Mat()
        bin.convertTo(bin8, CvType.CV_8U)
        bin.release()
        val contours = ArrayList<MatOfPoint>()
        val hier = Mat()
        Imgproc.findContours(bin8, contours, hier, Imgproc.RETR_LIST, Imgproc.CHAIN_APPROX_SIMPLE)
        hier.release()
        bin8.release()

        val boxes = ArrayList<Array<DoubleArray>>()
        val num = min(contours.size, options.maxCandidates)
        for (ci in 0 until num) {
            val contour = contours[ci]
            val c2f = MatOfPoint2f()
            contour.convertTo(c2f, CvType.CV_32F)
            val rect = Imgproc.minAreaRect(c2f)
            c2f.release()
            val mb = miniBoxes(rect)
            if (mb.sside < options.minSize) continue
            val score = boxScoreFast(predMat, mb.pts)
            if (options.boxThresh > score) continue

            // unclip
            val p = mb.pts
            var area = 0.0
            var perim = 0.0
            for (i in 0 until 4) {
                val a = p[i]; val b = p[(i + 1) % 4]
                area += a[0] * b[1] - b[0] * a[1]
                perim += sqrt((a[0] - b[0]) * (a[0] - b[0]) + (a[1] - b[1]) * (a[1] - b[1]))
            }
            area = abs(area) / 2.0
            if (perim <= 0.0) continue
            val dist = area * options.unclipRatio / perim
            val expanded = RotatedRect(
                rect.center,
                Size(rect.size.width + 2 * dist, rect.size.height + 2 * dist),
                rect.angle,
            )
            val mb2 = miniBoxes(minAreaRect(rotatedCorners(expanded)))
            if (mb2.sside < options.minSize + 2) continue
            val out = Array(4) { i ->
                val x = mb2.pts[i][0] / width * destW
                val y = mb2.pts[i][1] / height * destH
                doubleArrayOf(
                    min(max(round(x), 0.0), destW.toDouble()).toInt().toDouble(),
                    min(max(round(y), 0.0), destH.toDouble()).toInt().toDouble(),
                )
            }
            boxes.add(out)
        }
        contours.forEach { it.release() }
        predMat.release()
        return boxes
    }

    private fun rotatedCorners(r: RotatedRect): Array<DoubleArray> {
        val pts = arrayOfNulls<Point>(4)
        r.points(pts)
        return Array(4) { doubleArrayOf(pts[it]!!.x, pts[it]!!.y) }
    }

    private fun boxScoreFast(pred: Mat, box: Array<DoubleArray>): Double {
        val w = pred.cols()
        val h = pred.rows()
        val xmin = floor(box.minOf { it[0] }).toInt().coerceIn(0, w - 1)
        val xmax = ceil(box.maxOf { it[0] }).toInt().coerceIn(0, w - 1)
        val ymin = floor(box.minOf { it[1] }).toInt().coerceIn(0, h - 1)
        val ymax = ceil(box.maxOf { it[1] }).toInt().coerceIn(0, h - 1)
        val mask = Mat.zeros(ymax - ymin + 1, xmax - xmin + 1, CvType.CV_8U)
        val poly = MatOfPoint(*Array(4) { Point((box[it][0] - xmin).toInt().toDouble(), (box[it][1] - ymin).toInt().toDouble()) })
        Imgproc.fillPoly(mask, listOf(poly), Scalar(1.0))
        val sub = pred.submat(Rect(xmin, ymin, xmax - xmin + 1, ymax - ymin + 1))
        val mean = Core.mean(sub, mask).`val`[0]
        mask.release(); sub.release(); poly.release()
        return mean
    }

    private fun orderPointsClockwise(pts: Array<DoubleArray>): Array<DoubleArray> {
        val s = DoubleArray(4) { pts[it][0] + pts[it][1] }
        var imin = 0; var imax = 0
        for (i in 1 until 4) {
            if (s[i] < s[imin]) imin = i
            if (s[i] > s[imax]) imax = i
        }
        val rect = arrayOfNulls<DoubleArray>(4)
        rect[0] = pts[imin]
        rect[2] = pts[imax]
        val tmp = pts.indices.filter { it != imin && it != imax }.map { pts[it] }
        // diff = y - x
        var dmin = 0; var dmax = 0
        for (i in tmp.indices) {
            val d = tmp[i][1] - tmp[i][0]
            if (d < tmp[dmin][1] - tmp[dmin][0]) dmin = i
            if (d > tmp[dmax][1] - tmp[dmax][0]) dmax = i
        }
        rect[1] = tmp[dmin]
        rect[3] = tmp[dmax]
        return Array(4) { rect[it]!! }
    }

    private fun filterDetRes(boxes: List<Array<DoubleArray>>, imgH: Int, imgW: Int): List<Quad> {
        val out = ArrayList<Quad>()
        for (b in boxes) {
            val o = orderPointsClockwise(b)
            val q = Array(4) {
                doubleArrayOf(
                    floor(min(max(o[it][0], 0.0), (imgW - 1).toDouble())),
                    floor(min(max(o[it][1], 0.0), (imgH - 1).toDouble())),
                )
            }
            val rw = dist(q[0], q[1]).toInt()
            val rh = dist(q[0], q[3]).toInt()
            if (rw <= 3 || rh <= 3) continue
            out.add(Quad(pt(q[0]), pt(q[1]), pt(q[2]), pt(q[3])))
        }
        return out
    }

    private fun pt(a: DoubleArray) = Pt(a[0].toFloat(), a[1].toFloat())
    private fun dist(a: DoubleArray, b: DoubleArray) = sqrt((a[0] - b[0]) * (a[0] - b[0]) + (a[1] - b[1]) * (a[1] - b[1]))
    private fun dist(a: Pt, b: Pt): Double {
        val dx = (a.x - b.x).toDouble(); val dy = (a.y - b.y).toDouble()
        return sqrt(dx * dx + dy * dy)
    }

    /** predict_system.sorted_boxes */
    private fun sortedBoxes(boxes: List<Quad>): List<Quad> {
        val b = boxes.sortedWith(compareBy({ it.p0.y }, { it.p0.x })).toMutableList()
        for (i in 0 until b.size - 1) {
            for (j in i downTo 0) {
                if (abs(b[j + 1].p0.y - b[j].p0.y) < 10 && b[j + 1].p0.x < b[j].p0.x) {
                    val t = b[j]; b[j] = b[j + 1]; b[j + 1] = t
                } else break
            }
        }
        return b
    }

    /** utils.get_rotate_crop_image */
    private fun cropQuad(img: Mat, q: Quad): Mat {
        val cw = max(dist(q.p0, q.p1), dist(q.p2, q.p3)).toInt()
        val ch = max(dist(q.p0, q.p3), dist(q.p1, q.p2)).toInt()
        val src = MatOfPoint2f(
            Point(q.p0.x.toDouble(), q.p0.y.toDouble()), Point(q.p1.x.toDouble(), q.p1.y.toDouble()),
            Point(q.p2.x.toDouble(), q.p2.y.toDouble()), Point(q.p3.x.toDouble(), q.p3.y.toDouble()),
        )
        val dst = MatOfPoint2f(
            Point(0.0, 0.0), Point(cw.toDouble(), 0.0), Point(cw.toDouble(), ch.toDouble()), Point(0.0, ch.toDouble()),
        )
        val m = Imgproc.getPerspectiveTransform(src, dst)
        val out = Mat()
        Imgproc.warpPerspective(img, out, m, Size(cw.toDouble(), ch.toDouble()), Imgproc.INTER_CUBIC, Core.BORDER_REPLICATE)
        src.release(); dst.release(); m.release()
        if (out.rows() * 1.0 / out.cols() >= 1.5) {
            val rot = Mat()
            Core.rotate(out, rot, Core.ROTATE_90_COUNTERCLOCKWISE)
            out.release()
            return rot
        }
        return out
    }

    // ------------------------------------------------------------------ recognition internals

    private val recLut = FloatArray(256) { (it.toFloat() / 255f - 0.5f) / 0.5f }

    private fun resizeNormInto(img: Mat, batch: FloatArray, slot: Int, imgH: Int, imgW: Int) {
        val h = img.rows()
        val w = img.cols()
        val resizedW = min(imgW, ceil(imgH * w / h.toDouble()).toInt())
        val r = Mat()
        Imgproc.resize(img, r, Size(resizedW.toDouble(), imgH.toDouble()))
        val bytes = ByteArray(imgH * resizedW * 3)
        r.get(0, 0, bytes)
        r.release()
        val base = slot * 3 * imgH * imgW
        val plane = imgH * imgW
        for (y in 0 until imgH) {
            var p = y * resizedW * 3
            val row = y * imgW
            for (x in 0 until resizedW) {
                batch[base + row + x] = recLut[bytes[p].toInt() and 0xFF]
                batch[base + plane + row + x] = recLut[bytes[p + 1].toInt() and 0xFF]
                batch[base + 2 * plane + row + x] = recLut[bytes[p + 2].toInt() and 0xFF]
                p += 3
            }
        }
    }

    /** CTCLabelDecode: argmax, remove consecutive duplicates and blank (0), score = mean prob of kept steps. */
    private fun ctcDecode(p: FloatArray, off: Int, steps: Int, classes: Int): RecResult {
        val sb = StringBuilder()
        var sum = 0.0
        var cnt = 0
        var prev = -1
        for (t in 0 until steps) {
            val o = off + t * classes
            var best = 0
            var bv = p[o]
            for (c in 1 until classes) {
                val v = p[o + c]
                if (v > bv) { bv = v; best = c }
            }
            val keep = (t == 0 || best != prev) && best != 0
            prev = best
            if (keep && best < charset.size) {
                sb.append(charset[best])
                sum += bv
                cnt++
            }
        }
        return RecResult(sb.toString(), if (cnt == 0) 0f else (sum / cnt).toFloat())
    }
}
