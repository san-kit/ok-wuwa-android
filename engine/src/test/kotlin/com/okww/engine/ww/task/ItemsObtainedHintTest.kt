package com.okww.engine.ww.task

import ai.onnxruntime.OrtEnvironment
import com.okww.engine.core.Box
import com.okww.engine.ocr.PaddleOcr
import org.opencv.core.Rect
import org.opencv.imgcodecs.Imgcodecs
import java.io.File
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The phone's battle pass "Items Obtained" popup without buttons (it stalled the Daily Task's reward claim). */
class ItemsObtainedHintTest {
    private companion object {
        val ocr: PaddleOcr by lazy {
            nu.pattern.OpenCV.loadLocally()
            val dir = File("app/src/main/assets/models/ocr")
            PaddleOcr(OrtEnvironment.getEnvironment(), File(dir, "det.onnx").readBytes(), File(dir, "rec.onnx").readBytes(), File(dir, "dict.txt").readLines())
        }
    }

    /** OCR of the region `_waitForBattlePassRewards` reads, as frame boxes (threshold 0.8 like the task). */
    private fun texts(name: String): Triple<List<Box>, Int, Int> {
        nu.pattern.OpenCV.loadLocally()
        val img = Imgcodecs.imread("engine/src/test/resources/ocr/$name", Imgcodecs.IMREAD_COLOR)
        assertTrue(!img.empty(), "cannot read $name")
        val w = img.cols()
        val h = img.rows()
        val r = Rect((0.16 * w).toInt(), (0.18 * h).toInt(), (0.68 * w).toInt(), (0.78 * h).toInt())
        val lines = ocr.ocr(img.submat(r))
        val boxes = lines.filter { it.confidence >= 0.8f }.map { Box(it.x + r.x, it.y + r.y, it.width, it.height, it.confidence.toDouble(), it.text) }
        println("$name: " + boxes.joinToString { "${it.name}@(${it.x},${it.y})" })
        return Triple(boxes, w, h)
    }

    @Test
    fun findsTheHintUnderItemsObtained() {
        val (boxes, w, h) = texts("battle_pass_items_obtained.png")
        val hint = assertNotNull(itemsObtainedHint(boxes, w, h))
        assertTrue(hint.name!!.contains("blank", ignoreCase = true))
        assertTrue(hint.y > 0.8 * h && hint.y < 0.95 * h, "hint at the bottom: ${hint.y}")
    }

    @Test
    fun nothingOnOtherScreens() {
        for (name in listOf("world_1.png", "back.png")) {
            val (boxes, w, h) = texts(name)
            assertNull(itemsObtainedHint(boxes, w, h), name)
        }
    }

    @Test
    fun matchesTheTranslations() {
        for (s in listOf("Tap the blank area to continue", "Click blank space to close", "点击空白处继续", "點擊任意空白處關閉")) {
            assertTrue(TAP_BLANK_TO_CONTINUE.containsMatchIn(s), s)
        }
    }
}
