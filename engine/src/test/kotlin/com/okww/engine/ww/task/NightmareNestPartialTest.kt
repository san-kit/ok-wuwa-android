package com.okww.engine.ww.task

import ai.onnxruntime.OrtEnvironment
import com.okww.engine.core.DirTemplateSource
import com.okww.engine.core.FeatureSet
import com.okww.engine.ocr.PaddleOcr
import com.okww.engine.task.CaptureSource
import com.okww.engine.task.EngineHost
import com.okww.engine.task.GlobalConfig
import com.okww.engine.task.OcrResultLine
import com.okww.engine.task.TaskExecutor
import com.okww.engine.task.TextRecognizer
import com.okww.engine.task.TouchDevice
import com.okww.engine.ww.MobileInteraction
import com.okww.engine.ww.WWGame
import org.opencv.core.Mat
import org.opencv.imgcodecs.Imgcodecs
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A Nightmare Purification list with a part-cleared nest (frame: three nests 36/36, The Wastelands 15/36). Upstream
 * only farms 0/N nests, so a nest left part-cleared (a run cut short by a death) was never finished.
 */
class NightmareNestPartialTest {
    private companion object {
        val recognizer: TextRecognizer by lazy {
            nu.pattern.OpenCV.loadLocally()
            val dir = File("app/src/main/assets/models/ocr")
            val ocr = PaddleOcr(OrtEnvironment.getEnvironment(), File(dir, "det.onnx").readBytes(), File(dir, "rec.onnx").readBytes(), File(dir, "dict.txt").readLines())
            object : TextRecognizer {
                override fun ocr(image: Mat): List<OcrResultLine> =
                    ocr.ocr(image).map { OcrResultLine(it.text, it.confidence.toDouble(), it.x, it.y, it.width, it.height) }
                override fun recognize(crops: List<Mat>): List<Pair<String, Double>> =
                    ocr.recognize(crops).map { it.text to it.confidence.toDouble() }
            }
        }
    }

    private class FrameCapture(private val frame: Mat) : CaptureSource {
        override fun nextFrame(afterNanos: Long, timeoutMs: Long): Mat = frame.clone()
    }

    private val touch = object : TouchDevice {
        override val displayWidth = 3168
        override val displayHeight = 1440
        override fun down(id: Int, x: Float, y: Float) = true
        override fun move(id: Int, x: Float, y: Float) = true
        override fun up(id: Int) = true
        override fun cancelAll() {}
        override fun key(keyCode: Int, down: Boolean) = true
    }

    private val dir = Files.createTempDirectory("okww-nest").toFile()
    private var executor: TaskExecutor? = null

    @AfterTest
    fun cleanup() {
        executor?.stop()
        dir.deleteRecursively()
    }

    private fun task(): NightmareNestTask {
        nu.pattern.OpenCV.loadLocally()
        val frame = Imgcodecs.imread("engine/src/test/resources/ocr/book_nightmare_partial.png", Imgcodecs.IMREAD_COLOR)
        assertTrue(!frame.empty())
        val global = GlobalConfig(File(dir, "configs"))
        for (o in WWGame.globalOptions()) global.register(o)
        val interaction = MobileInteraction(touch)
        val featureSet = FeatureSet(
            listOf(DirTemplateSource(File("app/src/main/assets/templates"))),
            defaultHorizontalVariance = 0.002, defaultVerticalVariance = 0.002, defaultThreshold = 0.8,
            featureProcessor = WWGame::processFeature, hcenterFeatures = WWGame.hcenterFeatures, vcenterFeatures = WWGame.vcenterFeatures,
        )
        WWGame.applyLayout(global, interaction, featureSet, 3168)
        val ex = TaskExecutor(FrameCapture(frame), interaction, featureSet, { recognizer }, { null }, global, File(dir, "configs"), null, object : EngineHost {})
        executor = ex
        val task = NightmareNestTask()
        ex.registerTasks(listOf(task), emptyList())
        ex.start() // nothing enabled: the executor thread idles
        task.nextFrame()
        task._initQueue()
        return task
    }

    @Test
    fun aPartClearedNestIsFarmedWhileItMakesProgress() {
        val task = task()
        val nest = assertNotNull(task.findNest(), "The Wastelands 15/36")
        assertTrue(nest.box.y in 760..900, "the fourth row (its count at y ~ 850): ${nest.box}")
        assertEquals(15, task._nestDefeated[nest.cacheKey])

        // back in the book after the visit, still 15/36: no progress, not again in this run
        task.nextFrame()
        assertNull(task.findNest(), "no progress at 15/36")
        assertTrue(nest.cacheKey in task._unreachableNests)
    }
}
