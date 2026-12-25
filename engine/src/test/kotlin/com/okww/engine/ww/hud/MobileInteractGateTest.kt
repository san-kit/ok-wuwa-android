package com.okww.engine.ww.hud

import com.okww.engine.core.Box
import com.okww.engine.core.DirTemplateSource
import com.okww.engine.core.FeatureSet
import com.okww.engine.task.BaseTask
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
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The shortcut in front of the interaction-entry search (Auto Pick looks for it ten times a second): a region with too
 * few white pixels is skipped, a region that shows the entry never is. World frame captured on the phone; the entry's
 * icon is drawn where the game shows it.
 */
class MobileInteractGateTest {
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

    private class Probe : BaseTask() {
        override fun run(): Any? = null
    }

    private val dir = Files.createTempDirectory("okww-interact").toFile()
    private var executor: TaskExecutor? = null

    @AfterTest
    fun cleanup() {
        executor?.stop()
        dir.deleteRecursively()
    }

    private fun task(fixture: String): Probe {
        nu.pattern.OpenCV.loadLocally()
        val frame = Imgcodecs.imread("engine/src/test/resources/ocr/$fixture", Imgcodecs.IMREAD_COLOR)
        assertTrue(!frame.empty(), "cannot read $fixture")
        val global = GlobalConfig(File(dir, "configs"))
        for (o in WWGame.globalOptions()) global.register(o)
        val interaction = MobileInteraction(touch)
        val featureSet = FeatureSet(
            listOf(DirTemplateSource(File("app/src/main/assets/templates"))),
            defaultHorizontalVariance = 0.002, defaultVerticalVariance = 0.002, defaultThreshold = 0.8,
            featureProcessor = WWGame::processFeature, hcenterFeatures = WWGame.hcenterFeatures, vcenterFeatures = WWGame.vcenterFeatures,
        )
        WWGame.applyLayout(global, interaction, featureSet, 3168)
        val ex = TaskExecutor(FrameCapture(frame), interaction, featureSet, { null }, { null }, global, File(dir, "configs"), null, object : EngineHost {})
        executor = ex
        val t = Probe()
        ex.registerTasks(listOf(t), emptyList())
        ex.start() // unpaused (nothing is enabled, the executor thread idles); nextFrame() waits while paused
        assertNotNull(ex.nextFrame(2.0), "no frame")
        return t
    }

    private fun team(vararg names: String) = MobileTeam().apply { names.forEach { members += MobileTeam.Member(it, 0.9) } }

    /** Draws the scaled interaction icon (as the game shows it: white on dark) at its usual place. */
    private fun drawIcon(t: Probe) {
        val feature = t.getFeatureByName("mhud_interact")!!
        val icon = feature.mat
        val f = t.frame!!
        for (y in 0 until icon.rows()) for (x in 0 until icon.cols()) {
            val v = if (icon.get(y, x)[0] > 0) 255.0 else 40.0
            f.put(feature.y + y, feature.x + x, v, v, v)
        }
    }

    @Test
    fun anEmptyWorldRegionIsSkipped() {
        val t = task("world_1.png")
        val region = MobileCombatHud.interactRegion(t)
        assertFalse(MobileHud.mayContainGlyph(t, "mhud_interact", region, 0.7), "no white in the region")
        assertNull(MobileCombatHud.findInteract(t))
    }

    @Test
    fun theEntryIsNeverSkipped() {
        val t = task("world_1.png")
        drawIcon(t)
        val region = MobileCombatHud.interactRegion(t)
        assertTrue(MobileHud.mayContainGlyph(t, "mhud_interact", region, 0.7))
        val found = assertNotNull(MobileCombatHud.findInteract(t), "entry not found")
        val feature = t.getFeatureByName("mhud_interact")!!
        assertTrue(kotlin.math.abs(found.x - feature.x) <= 2 && kotlin.math.abs(found.y - feature.y) <= 2, "at $found")
    }

    @Test
    fun theBoundHoldsForPartlyCoveredIcons() {
        // every fifth white pixel of the icon covered (e.g. by an effect): still a match, and the gate lets it through
        val t = task("world_1.png")
        drawIcon(t)
        val feature = t.getFeatureByName("mhud_interact")!!
        val f = t.frame!!
        val icon = feature.mat
        var white = 0
        for (y in 0 until icon.rows()) for (x in 0 until icon.cols()) {
            if (icon.get(y, x)[0] > 0 && white++ % 5 == 0) f.put(feature.y + y, feature.x + x, 40.0, 40.0, 40.0)
        }
        val region = MobileCombatHud.interactRegion(t)
        val gate = MobileHud.mayContainGlyph(t, "mhud_interact", region, 0.7)
        val match = t.findOne("mhud_interact", box = region, threshold = 0.7, frameProcessor = MobileHud.binarizeWhite)
        assertNotNull(match, "the covered icon still matches")
        assertTrue(gate, "gate skipped a match: $match")
    }
}
