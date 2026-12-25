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
import com.okww.engine.ww.hud.MobileTeam
import org.opencv.core.Mat
import org.opencv.imgcodecs.Imgcodecs
import java.io.File
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * A downed member in the team (frame: Verina, the healer, downed in a boss fight): "switch to the healer" tapped her
 * grey portrait, which opens the revival item popup, then kept tapping for 6 s. The popup was gone when combat_once
 * looked for it, the fight was taken as over, and the task ended without fighting while the boss waited.
 */
class DownedMemberTest {
    private class FrameCapture(private val frame: Mat) : CaptureSource {
        override fun nextFrame(afterNanos: Long, timeoutMs: Long): Mat = frame.clone()
    }

    private class Fight : BaseCombatTask() {
        var revived = 0
        override fun reviveAction(): Boolean {
            revived++ // the real one travels to a beacon
            return true
        }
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

    private val dir = Files.createTempDirectory("okww-downed").toFile()
    private var executor: TaskExecutor? = null

    @AfterTest
    fun cleanup() {
        executor?.stop()
        dir.deleteRecursively()
    }

    @Test
    fun switchingToADownedHealerHandsOverToTheDeadCharacterHandling() {
        nu.pattern.OpenCV.loadLocally()
        // the revival item popup is open over the boss arena
        val frame = Imgcodecs.imread("engine/src/test/resources/ocr/mhud_revive_popup.png", Imgcodecs.IMREAD_COLOR)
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
        val task = Fight()
        ex.registerTasks(listOf(task), emptyList())
        ex.start()
        task.nextFrame()

        val team = task.scene.team
        team.members += MobileTeam.Member("char_iuno", 0.93)
        team.members += MobileTeam.Member("char_verina", 0.92)
        team.members += MobileTeam.Member("Augusta", 0.87)
        task.syncCharsWithTeam(currentIndex = 2) // Augusta on the field, Verina (healer) downed
        val start = System.nanoTime()

        assertFailsWith<CharRevivedException> { task.chars[2]!!.switchOtherChar(allowAutoCombat = true) }

        assertTrue((System.nanoTime() - start) / 1e9 < 4.0, "no 6 s of tapping")
        assertEquals(1, task.revived, "revived at a beacon, as after a death")
        assertEquals(0, taps.get(), "the popup is not tapped away")
    }
}
