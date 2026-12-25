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
import com.okww.engine.ww.chars.Augusta
import com.okww.engine.ww.hud.MobileTeam
import org.opencv.core.Mat
import org.opencv.imgcodecs.Imgcodecs
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The member on the field when a fight begins is a generic character until its portrait is recognised. The rotations
 * read the party only now and then, so in short boss fights the main DPS could stay generic for most or all of the
 * fight. In a fight the sleep check now reads the party while a member is unknown.
 */
class IdentifyUnknownMemberTest {
    private class FrameCapture(private val frame: Mat) : CaptureSource {
        override fun nextFrame(afterNanos: Long, timeoutMs: Long): Mat = frame.clone()
    }

    private class Fight : BaseCombatTask()

    private val touch = object : TouchDevice {
        override val displayWidth = 3168
        override val displayHeight = 1440
        override fun down(id: Int, x: Float, y: Float) = true
        override fun move(id: Int, x: Float, y: Float) = true
        override fun up(id: Int) = true
        override fun cancelAll() {}
        override fun key(keyCode: Int, down: Boolean) = true
    }

    private val dir = Files.createTempDirectory("okww-identify").toFile()
    private var executor: TaskExecutor? = null

    @AfterTest
    fun cleanup() {
        executor?.stop()
        dir.deleteRecursively()
    }

    @Test
    fun theUnknownMemberBecomesItsOwnCharacterDuringTheFight() {
        nu.pattern.OpenCV.loadLocally()
        // Iuno on the field, Augusta (not identified yet) and Verina off the field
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
        val task = Fight()
        ex.registerTasks(listOf(task), emptyList())
        ex.start()
        task.nextFrame()

        val team = task.scene.team
        team.members += MobileTeam.Member("char_iuno", 0.93)
        team.members += MobileTeam.Member("char_verina", 0.92)
        team.members += MobileTeam.Member(null, 0.0)
        task.syncCharsWithTeam(currentIndex = 0)
        assertEquals("unknown", task.chars[2]?.charName, "a generic character stands for the unknown member")

        task.identifyUnknownMember()

        assertEquals("Augusta", team.members[2].name)
        assertTrue(task.chars[2] is Augusta, "Augusta's own rotation from now on: ${task.chars[2]}")
        assertEquals(listOf("char_iuno", "char_verina"), task.chars.take(2).map { it?.charName }, "the others unchanged")
    }
}
