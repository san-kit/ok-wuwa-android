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
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The party tracker with a downed member, on frames captured on the phone in a boss fight (Verina downed, her
 * off-field portrait greyscale). In that fight the tracker lost her portrait, could not switch to her and reset the
 * team mid-fight ("never shows a portrait"). Fixtures: the right edge of the frame only.
 */
class MobileTeamTest {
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

    private val dir = Files.createTempDirectory("okww-team").toFile()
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

    @Test
    fun aDownedMembersGreyPortraitIsStillThatMember() {
        // Verina downed (grey, top), Augusta (bottom), Cartethyia on the field
        val t = task("mteam_downed_top.png")
        val team = team("char_verina", "Augusta", "char_cartethyia")
        val v = team.visible(t)
        val top = assertNotNull(v[0], "grey portrait not recognised")
        assertEquals("char_verina", top.name)
        assertEquals("Augusta", v[1]?.name)
        val (hud, current, size) = team.update(t)
        assertTrue(hud, "world HUD")
        assertEquals(2, current, "Cartethyia is on the field")
        assertEquals(3, size)
        assertEquals(listOf("char_verina", "Augusta", "char_cartethyia"), team.members.map { it.name }, "no team reset")
        // switching to Verina taps her portrait (the game then offers a revival item, as on PC)
        assertEquals(MobileHud.portraitBox(t, 0), team.portraitOf(t, 0))
    }

    @Test
    fun aGreyPortraitOverAColourfulBackdrop() {
        // Verina downed (grey, top, over orange grass), Cartethyia (bottom), Augusta on the field
        val t = task("mteam_downed_top_2.png")
        val team = team("char_verina", "Augusta", "char_cartethyia")
        val v = team.visible(t)
        assertEquals("char_verina", v[0]?.name)
        assertEquals("char_cartethyia", v[1]?.name)
        assertEquals(1, team.update(t).second, "Augusta is on the field")
    }

    @Test
    fun anUnrecognisedPortraitIsTheOneTheOtherMemberLeaves() {
        val t = task("mteam_downed_top.png")
        val team = team("char_verina", "Augusta", "char_cartethyia")
        assertEquals(2, team.update(t).second)
        // a member whose portrait reads as someone else (a form change, effects over it): the bottom box is Augusta,
        // so the top one must be the wanted member, like its number key on PC
        team.members[0].name = "char_zani"
        t.executor.resetScene()
        val v = team.visible(t)
        assertEquals("char_verina", v[0]?.name, "a name that is no member")
        assertEquals(MobileHud.portraitBox(t, 0), team.portraitOf(t, 0))
        // the member that was on the field when the tracker started has no name until its portrait is recognised
        team.members[0].name = null
        t.executor.resetScene()
        assertEquals(MobileHud.portraitBox(t, 0), team.portraitOf(t, 0))
        // the member on the field or an unknown one cannot be told apart that way
        assertNull(team.portraitOf(t, 2))
        // a misread name that is no member does not block it
        val misread = listOf(MobileTeam.Seen(Box(0, 0, 1, 1), "char_rover", 0.81), v[1])
        assertEquals(0, team.eliminated(misread, 0))
        // but a recognised member in the other box does
        val both = listOf(MobileTeam.Seen(Box(0, 0, 1, 1), "Augusta", 0.9), v[1])
        assertEquals(-1, team.eliminated(both, 0))
    }
}
