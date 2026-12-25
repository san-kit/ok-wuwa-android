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
import com.okww.engine.ww.combat.BaseCombatTask
import com.okww.engine.ww.combat.ChallengeFailedException
import org.opencv.core.Mat
import org.opencv.imgcodecs.Imgcodecs
import java.io.File
import java.nio.file.Files
import java.util.Collections
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The "Challenge Failed" screen of a team challenge (the whole team defeated): Exit / Restart, "Leaving in 255s". The
 * screen ignores BACK: tasks searched for an echo on it and sent BACK until they gave up. Fixture: the middle of the
 * frame only.
 */
class ChallengeFailedTest {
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

    /** A fight that is over (the failed screen is up); the real wait for the world would take 60 s here. */
    private class EndedFight : BaseCombatTask() {
        override fun inCombat(target: Boolean): Boolean = false
        override fun switchHealerEnabled() = false
        override fun combatEnd() {}
        override fun waitInTeamAndWorld(timeOut: Double, raiseIfNotFound: Boolean, esc: Boolean) = true
    }

    /** Display points touched (3168x1440). */
    private val taps = Collections.synchronizedList(ArrayList<Pair<Float, Float>>())
    private val backKeys = Collections.synchronizedList(ArrayList<Int>())
    private val touch = object : TouchDevice {
        override val displayWidth = 3168
        override val displayHeight = 1440
        override fun down(id: Int, x: Float, y: Float) = true.also { taps += x to y }
        override fun move(id: Int, x: Float, y: Float) = true
        override fun up(id: Int) = true
        override fun cancelAll() {}
        override fun key(keyCode: Int, down: Boolean) = true.also { if (down) backKeys += keyCode }
    }

    private val dir = Files.createTempDirectory("okww-failed").toFile()
    private var executor: TaskExecutor? = null

    @AfterTest
    fun cleanup() {
        executor?.stop()
        dir.deleteRecursively()
    }

    private fun <T : BaseWWTask> task(fixture: String, task: T): T {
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
        val ex = TaskExecutor(FrameCapture(frame), interaction, featureSet, { recognizer }, { null }, global, File(dir, "configs"), null, object : EngineHost {})
        executor = ex
        ex.registerTasks(listOf(task), emptyList())
        ex.start() // nothing enabled: the executor thread idles
        task.nextFrame()
        return task
    }

    /** The Exit button is at x ~1250, y ~1230 on the display; Restart at x ~1920. */
    private fun assertTappedExitOnly() {
        assertEquals(1, taps.size, "one tap: $taps")
        val (x, y) = taps[0]
        assertTrue(x in 1100f..1400f && y in 1150f..1300f, "Exit, not Restart: ($x, $y)")
    }

    @Test
    fun theFailedScreenIsLeftThroughExit() {
        val t = task("challenge_failed.png", EndedFight())
        val exit = assertNotNull(t.challengeFailedExit(), "Exit on the failed screen")
        assertTrue(exit.x < t.width / 2, "the left button: $exit")
        assertTrue(t.leaveChallengeFailed())
        assertTappedExitOnly()
        assertTrue(backKeys.isEmpty(), "no BACK")
    }

    @Test
    fun aFightThatEndsOnTheFailedScreenLeavesItAndSaysSo() {
        val t = task("challenge_failed.png", EndedFight())
        // the nest task went on searching for the echo on this screen
        assertFailsWith<ChallengeFailedException> { t.combatOnce(waitCombatTime = 0.0, raiseIfNotFound = false) }
        assertTappedExitOnly()
    }

    @Test
    fun theWorldIsNoFailedScreen() {
        val t = task("mteam_placeholder_augusta.png", EndedFight())
        assertNull(t.challengeFailedExit())
        assertFalse(t.leaveChallengeFailed())
        assertTrue(taps.isEmpty())
    }

    @Test
    fun theRevivalPopupIsNoFailedScreen() {
        // the world HUD is hidden there too, so the title decides
        val t = task("mhud_revive_popup.png", EndedFight())
        assertNull(t.challengeFailedExit())
        assertTrue(taps.isEmpty())
    }
}
