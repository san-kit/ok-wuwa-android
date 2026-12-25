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
import kotlin.test.assertTrue

/**
 * Farm 4C Echo in a boss arena (Thundering Mephis): the boss idles until locked on. The round waited 5 s for combat,
 * then searched for an echo (taking the idle boss for one) and ended without a fight.
 */
class FarmEchoRealmStartTest {
    private class FrameCapture(private val frame: Mat) : CaptureSource {
        override fun nextFrame(afterNanos: Long, timeoutMs: Long): Mat = frame.clone()
    }

    private class Farm : FarmEchoTask() {
        val fights = ArrayList<Pair<Double, Boolean>>()
        override fun combatOnce(waitCombatTime: Double, raiseIfNotFound: Boolean, target: Boolean): Boolean? {
            fights += waitCombatTime to target
            return null
        }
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

    private val dir = Files.createTempDirectory("okww-farm").toFile()
    private var executor: TaskExecutor? = null

    @AfterTest
    fun cleanup() {
        executor?.stop()
        dir.deleteRecursively()
    }

    @Test
    fun theFirstFightInABossArenaWaitsForTheBossWithLockOn() {
        nu.pattern.OpenCV.loadLocally()
        val frame = Imgcodecs.imread("engine/src/test/resources/ocr/mteam_placeholder_augusta.png", Imgcodecs.IMREAD_COLOR)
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
        val task = Farm()
        ex.registerTasks(listOf(task), emptyList())
        ex.start()

        task.fightRound(enteredBossRealm = true)
        task.fightRound(enteredBossRealm = false)

        assertEquals(listOf(FarmEchoTask.REALM_START_WAIT to true, 5.0 to false), task.fights)
        assertTrue(FarmEchoTask.REALM_START_WAIT > 5.0, "longer than upstream's 5 s")
    }
}
