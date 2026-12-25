package com.okww.engine.ww.task

import com.okww.engine.core.DirTemplateSource
import com.okww.engine.core.FeatureSet
import com.okww.engine.task.CaptureSource
import com.okww.engine.task.EngineHost
import com.okww.engine.task.GlobalConfig
import com.okww.engine.task.TaskExecutor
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
import kotlin.test.assertTrue

/**
 * The guidebook's tab column (the Daily Task failed with "can't find gray_book_boss" after an engine start in
 * portrait: the safe-area insets were scaled by the portrait display width and moved the search box off the icons).
 * Real templates, phone layout, a captured frame of the book open on its Activity tab.
 */
class BookTabTest {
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

    private val dir = Files.createTempDirectory("okww-book").toFile()
    private var executor: TaskExecutor? = null

    @AfterTest
    fun cleanup() {
        executor?.stop()
        dir.deleteRecursively()
    }

    private fun task(fixture: String, displayWidth: Int = 3168): DailyTask {
        nu.pattern.OpenCV.loadLocally()
        val frame = Imgcodecs.imread("engine/src/test/resources/ocr/$fixture", Imgcodecs.IMREAD_COLOR)
        assertTrue(!frame.empty(), "cannot read $fixture")
        val global = GlobalConfig(File(dir, "configs"))
        for (o in WWGame.globalOptions()) global.register(o)
        val interaction = MobileInteraction(touch)
        // as EngineCore builds it
        val featureSet = FeatureSet(
            listOf(DirTemplateSource(File("app/src/main/assets/templates"))),
            defaultHorizontalVariance = 0.002, defaultVerticalVariance = 0.002, defaultThreshold = 0.8,
            featureProcessor = WWGame::processFeature, hcenterFeatures = WWGame.hcenterFeatures, vcenterFeatures = WWGame.vcenterFeatures,
        )
        WWGame.applyLayout(global, interaction, featureSet, displayWidth)
        val ex = TaskExecutor(FrameCapture(frame), interaction, featureSet, { null }, { null }, global, File(dir, "configs"), null, object : EngineHost {})
        executor = ex
        val task = DailyTask()
        ex.registerTasks(listOf(task), emptyList())
        ex.start() // unpaused (nothing is enabled, the executor thread idles)
        return task
    }

    @Test
    fun theTabsAreFound() {
        val task = task("book_activity_selected.png")
        // also the selected (highlighted) Activity tab: the gray template scores ~0.73 on it
        val quest = assertNotNull(task.waitBook("gray_book_quest", timeOut = 2.0), "selected Activity tab")
        // the Activity icon is at about (119..176, 156..223) in this 2376x1080 frame
        assertTrue(quest.x in 100..140 && quest.y in 140..175, "at the Activity icon: $quest")
        assertEquals("gray_book_boss", task.waitBook("gray_book_boss", timeOut = 2.0)?.name)
        assertEquals("gray_book_all_monsters", task.waitBook("gray_book_all_monsters", timeOut = 2.0)?.name)
    }

    @Test
    fun theBookColumnIsPlacedForTheLandscapeDisplay() {
        // the safe-area insets are landscape screen pixels: box_gray_book must cover the icons (x 110..180)
        val box = task("book_activity_selected.png").getBoxByName("box_gray_book")
        assertTrue(box.x <= 110 && box.x + box.width >= 180, "covers the icon column: $box")
    }
}
