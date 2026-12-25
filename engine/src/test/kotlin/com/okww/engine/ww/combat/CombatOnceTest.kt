package com.okww.engine.ww.combat

import com.okww.engine.core.DirTemplateSource
import com.okww.engine.core.FeatureSet
import com.okww.engine.task.CaptureSource
import com.okww.engine.task.EngineHost
import com.okww.engine.task.GlobalConfig
import com.okww.engine.task.TaskExecutor
import com.okww.engine.task.TouchDevice
import com.okww.engine.ww.MobileInteraction
import com.okww.engine.ww.WWGame
import com.okww.engine.ww.chars.BaseChar
import org.opencv.core.Mat
import org.opencv.imgcodecs.Imgcodecs
import java.io.File
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * combat_once with no current character (the party HUD unreadable for a frame): upstream's
 * `get_current_char().perform()` throws; Auto Combat already waited for the next frame, the other combat tasks
 * (Nightmare Nest, Tacet, Forgery, Farm 4C Echo) now do too.
 */
class CombatOnceTest {
    private class FrameCapture(private val frame: Mat) : CaptureSource {
        override fun nextFrame(afterNanos: Long, timeoutMs: Long): Mat = frame.clone()
    }

    /** A fight that lasts [seconds] (or [checks] combat checks) with no current character. */
    private class NoTeamCombat(private val checks: Int = 3, seconds: Double = 0.0) : BaseCombatTask() {
        @Volatile var combatChecks = 0
        private val end = System.nanoTime() + (seconds * 1e9).toLong()
        override fun inCombat(target: Boolean): Boolean = ++combatChecks <= checks || System.nanoTime() < end
        override fun getCurrentChar(raiseException: Boolean): BaseChar? = null
        override fun switchHealerEnabled() = false
        override fun combatEnd() {}
        override fun waitInTeamAndWorld(timeOut: Double, raiseIfNotFound: Boolean, esc: Boolean) = true
    }

    private val taps = AtomicInteger()
    private val touch = object : TouchDevice {
        override val displayWidth = 3168
        override val displayHeight = 1440
        override fun down(id: Int, x: Float, y: Float) = true.also { taps.incrementAndGet() }
        override fun move(id: Int, x: Float, y: Float) = true
        override fun up(id: Int) = true
        override fun cancelAll() {}
        override fun key(keyCode: Int, down: Boolean) = true
    }

    private val dir = Files.createTempDirectory("okww-combat").toFile()
    private var executor: TaskExecutor? = null

    @AfterTest
    fun cleanup() {
        executor?.stop()
        dir.deleteRecursively()
    }

    private fun start(task: NoTeamCombat): NoTeamCombat {
        nu.pattern.OpenCV.loadLocally()
        val frame = Imgcodecs.imread("engine/src/test/resources/ocr/book_activity_selected.png", Imgcodecs.IMREAD_COLOR)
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
        val ex = TaskExecutor(FrameCapture(frame), interaction, featureSet, { null }, { null }, global, File(dir, "configs"), null, object : EngineHost {})
        executor = ex
        ex.registerTasks(listOf(task), emptyList())
        ex.start()
        task.nextFrame()
        return task
    }

    @Test
    fun noCurrentCharacterWaitsForTheNextFrame() {
        val task = start(NoTeamCombat())
        task.combatOnce(waitCombatTime = 0.0, raiseIfNotFound = false) // threw a NullPointerException
        assertTrue(task.combatChecks > 3, "ran until the fight ended")
        assertEquals(0, taps.get(), "a moment without a character is only waited out")
    }

    @Test
    fun noCurrentCharacterForLongerAttacksMeanwhile() {
        // with no character loaded the loop only waited: in a team challenge the character on the field stood still
        // until the team was defeated
        val task = start(NoTeamCombat(checks = 0, seconds = 2.0))
        task.combatOnce(waitCombatTime = 0.0, raiseIfNotFound = false)
        assertTrue(taps.get() >= 2, "tapped attack after ${BaseCombatTask.NO_CHAR_ATTACK_AFTER} s: ${taps.get()} taps")
    }
}
