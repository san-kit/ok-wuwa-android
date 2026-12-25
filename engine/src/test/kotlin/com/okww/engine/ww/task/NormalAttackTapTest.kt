package com.okww.engine.ww.task

import com.okww.engine.core.DirTemplateSource
import com.okww.engine.core.FeatureSet
import com.okww.engine.task.CaptureSource
import com.okww.engine.task.EngineHost
import com.okww.engine.task.GlobalConfig
import com.okww.engine.task.Interaction
import com.okww.engine.task.TaskExecutor
import com.okww.engine.task.TouchDevice
import com.okww.engine.ww.MobileInteraction
import com.okww.engine.ww.WWGame
import org.opencv.core.Mat
import org.opencv.imgcodecs.Imgcodecs
import java.io.File
import java.nio.file.Files
import java.util.Collections
import kotlin.math.abs
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Normal attacks: upstream clicks the middle of the game window (a left click anywhere is an attack on PC). On the
 * phone the empty screen ignores taps, so a click without coordinates must land on the attack button. Characters
 * stood still with only skills and ultimates when it tapped the screen centre.
 */
class NormalAttackTapTest {
    private class FrameCapture(private val frame: Mat) : CaptureSource {
        override fun nextFrame(afterNanos: Long, timeoutMs: Long): Mat = frame.clone()
    }

    private val downs: MutableList<Triple<Int, Float, Float>> = Collections.synchronizedList(ArrayList())
    private val ups: MutableList<Int> = Collections.synchronizedList(ArrayList())

    private val touch = object : TouchDevice {
        override val displayWidth = 3168
        override val displayHeight = 1440
        override fun down(id: Int, x: Float, y: Float): Boolean { downs += Triple(id, x, y); return true }
        override fun move(id: Int, x: Float, y: Float) = true
        override fun up(id: Int): Boolean { ups += id; return true }
        override fun cancelAll() {}
        override fun key(keyCode: Int, down: Boolean) = true
    }

    /** What the PC build gets: plain clicks. */
    private class PcInteraction : Interaction {
        val clicks = Collections.synchronizedList(ArrayList<String>())
        override fun click(x: Int, y: Int, downTime: Double, key: String) { clicks += "$key $x $y" }
        override fun mouseDown(x: Int, y: Int, key: String) {}
        override fun mouseUp(key: String) {}
        override fun swipe(fromX: Int, fromY: Int, toX: Int, toY: Int, durationMs: Int, settleTime: Double) {}
        override fun scroll(x: Int, y: Int, count: Int) {}
        override fun sendKey(key: String, downTime: Double) {}
        override fun sendKeyDown(key: String) {}
        override fun sendKeyUp(key: String) {}
        override fun back() {}
        override fun releaseAll() {}
        override fun setFrameSize(width: Int, height: Int) {}
    }

    private val dir = Files.createTempDirectory("okww-attack").toFile()
    private var executor: TaskExecutor? = null

    @AfterTest
    fun cleanup() {
        executor?.stop()
        dir.deleteRecursively()
    }

    private fun task(interaction: Interaction): DailyTask {
        nu.pattern.OpenCV.loadLocally()
        val frame = Imgcodecs.imread("engine/src/test/resources/ocr/book_activity_selected.png", Imgcodecs.IMREAD_COLOR)
        assertTrue(!frame.empty())
        val global = GlobalConfig(File(dir, "configs"))
        for (o in WWGame.globalOptions()) global.register(o)
        val featureSet = FeatureSet(
            listOf(DirTemplateSource(File("app/src/main/assets/templates"))),
            defaultHorizontalVariance = 0.002, defaultVerticalVariance = 0.002, defaultThreshold = 0.8,
            featureProcessor = WWGame::processFeature, hcenterFeatures = WWGame.hcenterFeatures, vcenterFeatures = WWGame.vcenterFeatures,
        )
        if (interaction is MobileInteraction) WWGame.applyLayout(global, interaction, featureSet, 3168)
        val ex = TaskExecutor(FrameCapture(frame), interaction, featureSet, { null }, { null }, global, File(dir, "configs"), null, object : EngineHost {})
        executor = ex
        val task = DailyTask()
        ex.registerTasks(listOf(task), emptyList())
        ex.start()
        task.nextFrame()
        return task
    }

    private fun assertNear(expected: Pair<Float, Float>, actual: Triple<Int, Float, Float>, what: String) {
        assertTrue(abs(expected.first - actual.second) < 1f && abs(expected.second - actual.third) < 1f, "$what: expected $expected, got (${actual.second}, ${actual.third})")
    }

    @Test
    fun clickWithoutCoordinatesTapsTheAttackButton() {
        val interaction = MobileInteraction(touch)
        val task = task(interaction)
        val attack = interaction.hudToDisplay(interaction.hud.attack)
        assertTrue(attack.first > 2000 && attack.second > 1000, "attack button bottom right: $attack")

        task.click() // BaseChar.normalAttack, continuesNormalAttack, Hiyuki's click(interval = 0.1) ...
        task.click(-1.0, -1.0, downTime = 0.01) // BaseChar.click
        assertEquals(2, downs.size)
        downs.forEach { assertNear(attack, it, "normal attack") }
        assertEquals(2, ups.size, "every tap is released")
    }

    @Test
    fun clickWithCoordinatesStillTapsThatPoint() {
        val interaction = MobileInteraction(touch)
        val task = task(interaction)
        task.click(1188.0, 540.0) // frame centre (2376x1080) -> display centre
        assertEquals(1, downs.size)
        assertNear(1584f to 720f, downs[0], "frame point")
    }

    @Test
    fun heavyAttackHoldsTheAttackButton() {
        val interaction = MobileInteraction(touch)
        val task = task(interaction)
        task.mouseDown()
        task.mouseUp()
        assertEquals(1, downs.size)
        assertNear(interaction.hudToDisplay(interaction.hud.attack), downs[0], "heavy attack")
        assertEquals(1, ups.size)
    }

    @Test
    fun pcClickWithoutCoordinatesStaysInTheMiddle() {
        val interaction = PcInteraction()
        val task = task(interaction)
        task.click()
        assertEquals(listOf("left 1188 540"), interaction.clicks.toList(), "upstream: the centre of the game window")
    }
}
