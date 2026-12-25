package com.okww.engine.perf

import ai.onnxruntime.OrtEnvironment
import com.okww.engine.ocr.PaddleOcr
import org.opencv.imgcodecs.Imgcodecs
import java.io.File
import kotlin.test.Test

/** Manual benchmark (skipped unless -Dokww.ocrbench=<frame.png>): full-frame OCR latency. */
class OcrSpeedTest {
    @Test
    fun fullFrame() {
        val path = System.getProperty("okww.ocrbench") ?: return
        nu.pattern.OpenCV.loadLocally()
        val frame = Imgcodecs.imread(path, Imgcodecs.IMREAD_COLOR)
        val dir = File("app/src/main/assets/models/ocr")
        PaddleOcr(OrtEnvironment.getEnvironment(), File(dir, "det.onnx").readBytes(), File(dir, "rec.onnx").readBytes(), File(dir, "dict.txt").readLines()).use { ocr ->
            repeat(3) { ocr.ocr(frame) }
            val times = (1..10).map { val t0 = System.nanoTime(); val n = ocr.ocr(frame).size; (System.nanoTime() - t0) / 1_000_000 to n }
            println("OCRBENCH lines=${times.first().second} ms=${times.map { it.first }} avg=${times.map { it.first }.average()}")
        }
    }
}
