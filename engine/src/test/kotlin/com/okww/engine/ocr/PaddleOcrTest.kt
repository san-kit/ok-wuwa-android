package com.okww.engine.ocr

import ai.onnxruntime.OrtEnvironment
import com.okww.engine.yolo.YoloDetector
import org.opencv.core.Mat
import org.opencv.imgcodecs.Imgcodecs
import org.opencv.imgproc.Imgproc
import java.io.File
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class PaddleOcrTest {
    companion object {
        private val env: OrtEnvironment by lazy { OrtEnvironment.getEnvironment() }
        private val ocr: PaddleOcr by lazy {
            nu.pattern.OpenCV.loadLocally()
            val dir = File("app/src/main/assets/models/ocr")
            PaddleOcr(env, File(dir, "det.onnx").readBytes(), File(dir, "rec.onnx").readBytes(), File(dir, "dict.txt").readLines())
        }

        fun load(name: String): Mat {
            nu.pattern.OpenCV.loadLocally()
            val m = Imgcodecs.imread("engine/src/test/resources/ocr/$name", Imgcodecs.IMREAD_COLOR)
            assertTrue(!m.empty(), "cannot read $name")
            return m
        }
    }

    private fun run(name: String): List<OcrLine> {
        val img = load(name)
        ocr.ocr(img) // warmup
        val t0 = System.nanoTime()
        val lines = ocr.ocr(img)
        val ms = (System.nanoTime() - t0) / 1e6
        println("=== $name ${img.cols()}x${img.rows()}: ${lines.size} lines in %.0f ms".format(ms))
        for (l in lines) println("  [%.2f] (%d,%d %dx%d) %s".format(l.confidence, l.x, l.y, l.width, l.height, l.text))
        return lines
    }

    private fun List<OcrLine>.has(sub: String) = any { it.text.contains(sub, ignoreCase = true) }

    @Test
    fun worldHud() {
        val lines = run("world_1.png")
        assertTrue(lines.isNotEmpty())
        assertTrue(lines.has("Chamber") || lines.has("navigate") || lines.has("User ID"), "expected HUD text")
    }

    @Test
    fun exitDialog() {
        val lines = run("back.png")
        assertTrue(lines.has("exit the game"), "dialog text")
        assertTrue(lines.has("Exit"))
        assertTrue(lines.has("Return to Login"))
    }

    @Test
    fun currentScreen() {
        run("s.png")
    }

    @Test
    fun recOnlyCrop() {
        val img = load("back.png")
        val lines = ocr.ocr(img)
        val l = lines.first { it.text.contains("Exit", true) }
        val crop = img.submat(org.opencv.core.Rect(l.x, l.y, l.width.coerceAtLeast(1), l.height.coerceAtLeast(1)))
        val r = ocr.recognize(listOf(crop))
        println("rec-only: $r")
        assertTrue(r.single().text.contains("Exit", true))
    }

    @Test
    fun yoloSmoke() {
        nu.pattern.OpenCV.loadLocally()
        val y = YoloDetector(env, File("app/src/main/assets/models/echo.onnx").readBytes())
        for (n in listOf("world_1.png", "s.png")) {
            val img = load(n)
            y.detect(img)
            val t0 = System.nanoTime()
            val d = y.detect(img, 0.3f)
            println("yolo $n: ${d.size} dets in %.0f ms: $d".format((System.nanoTime() - t0) / 1e6))
            assertNotNull(d)
        }
    }
}
