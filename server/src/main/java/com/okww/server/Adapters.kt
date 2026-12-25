package com.okww.server

import com.okww.engine.core.Box
import com.okww.engine.ocr.PaddleOcr
import com.okww.engine.task.CaptureSource
import com.okww.engine.task.ObjectDetector
import com.okww.engine.task.OcrResultLine
import com.okww.engine.task.TextRecognizer
import com.okww.engine.task.TouchDevice
import com.okww.engine.yolo.YoloDetector
import com.okww.rootsys.DisplayGeometry
import com.okww.rootsys.InputInjector
import com.okww.rootsys.RootSys
import com.okww.rootsys.ScreenCapture
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.imgproc.Imgproc

/** BGR frames straight from the mirrored display's ImageReader plane (one conversion pass, no intermediate copy). */
class RootCaptureSource(private val cap: ScreenCapture) : CaptureSource {
    @Volatile
    var framesDelivered = 0L
        private set

    override fun nextFrame(afterNanos: Long, timeoutMs: Long): Mat? {
        val m = cap.awaitAndRead(afterNanos, timeoutMs) { plane, w, h, rowStride, _, _, _ ->
            val rgba = Mat(h, w, CvType.CV_8UC4, plane, rowStride.toLong())
            val bgr = Mat()
            Imgproc.cvtColor(rgba, bgr, Imgproc.COLOR_RGBA2BGR)
            rgba.release()
            bgr
        }
        if (m != null) framesDelivered++
        return m
    }

    override fun close() = cap.close()
}

/** Touch injection in logical display coordinates. */
class RootTouchDevice(private val injector: InputInjector) : TouchDevice {
    @Volatile
    private var geometry: DisplayGeometry = RootSys.mainDisplay()

    override val displayWidth: Int get() = geometry.width
    override val displayHeight: Int get() = geometry.height
    override val displayRotation: Int get() = geometry.rotation

    override fun refresh() {
        try {
            geometry = RootSys.mainDisplay()
        } catch (_: Throwable) {
        }
    }

    override fun down(id: Int, x: Float, y: Float) = injector.down(id, x, y)
    override fun move(id: Int, x: Float, y: Float) = injector.move(id, x, y)
    override fun up(id: Int) = injector.up(id)

    /** Lift every finger one by one (some games ignore ACTION_CANCEL and keep a stuck touch). */
    override fun cancelAll() {
        val ids = injector.activePointers()
        for (i in ids.indices.reversed()) injector.up(ids[i])
    }

    override fun key(keyCode: Int, down: Boolean) = injector.key(keyCode, down)
    override fun text(text: String) = injector.text(text)

    override fun imeShown(): Boolean? = try {
        val p = ProcessBuilder("dumpsys", "input_method").redirectErrorStream(true).start()
        val out = p.inputStream.bufferedReader().use { it.readText() }
        p.waitFor()
        when {
            out.contains("mInputShown=true") -> true
            out.contains("mInputShown=false") -> false
            else -> null
        }
    } catch (_: Throwable) {
        null
    }
}

class PaddleOcrRecognizer(private val ocr: PaddleOcr) : TextRecognizer {
    override fun ocr(image: Mat): List<OcrResultLine> =
        ocr.ocr(image).map { OcrResultLine(it.text, it.confidence.toDouble(), it.x, it.y, it.width, it.height) }

    override fun recognize(crops: List<Mat>): List<Pair<String, Double>> =
        ocr.recognize(crops).map { it.text to it.confidence.toDouble() }
}

class YoloObjectDetector(private val yolo: YoloDetector) : ObjectDetector {
    override fun detect(image: Mat, threshold: Double, label: Int): List<Box> =
        yolo.detect(image, threshold.toFloat(), label).map { Box(it.x, it.y, it.width, it.height, it.confidence.toDouble(), it.name) }
}
