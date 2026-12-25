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
import com.okww.engine.ww.hud.MobileHud
import com.okww.engine.ww.hud.MobileTeam
import org.opencv.core.Mat
import org.opencv.core.Point
import org.opencv.core.Scalar
import org.opencv.imgcodecs.Imgcodecs
import org.opencv.imgproc.Imgproc
import java.io.File
import java.nio.file.Files
import java.util.Collections
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Right after Augusta's majesty (her held liberation) the off-field portraits stay unreadable for ~8-11 s. A switch
 * then missed them six times within a second, the party tracker reset the team, and the characters were rebuilt from
 * the empty team ([null, null]) and never loaded again, though the tracker named everyone again within seconds: no one
 * fought until the team was defeated. Frame: Iuno on the field, Augusta and Verina off the field.
 */
class UnreadablePortraitsTest {
    private class FrameCapture(@Volatile var frame: Mat) : CaptureSource {
        override fun nextFrame(afterNanos: Long, timeoutMs: Long): Mat = frame.clone()
    }

    private class Fight : BaseCombatTask()

    /** Display points touched (3168x1440). */
    private val taps = Collections.synchronizedList(ArrayList<Pair<Float, Float>>())
    private val touch = object : TouchDevice {
        override val displayWidth = 3168
        override val displayHeight = 1440
        override fun down(id: Int, x: Float, y: Float) = true.also { taps += x to y }
        override fun move(id: Int, x: Float, y: Float) = true
        override fun up(id: Int) = true
        override fun cancelAll() {}
        override fun key(keyCode: Int, down: Boolean) = true
    }

    private val dir = Files.createTempDirectory("okww-unreadable").toFile()
    private var executor: TaskExecutor? = null
    private lateinit var capture: FrameCapture

    @AfterTest
    fun cleanup() {
        executor?.stop()
        dir.deleteRecursively()
    }

    private fun fight(fixture: String = "mteam_placeholder_augusta.png"): Fight {
        nu.pattern.OpenCV.loadLocally()
        val frame = Imgcodecs.imread("engine/src/test/resources/ocr/$fixture", Imgcodecs.IMREAD_COLOR)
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
        capture = FrameCapture(frame)
        val ex = TaskExecutor(capture, interaction, featureSet, { null }, { null }, global, File(dir, "configs"), null, object : EngineHost {})
        executor = ex
        val task = Fight()
        ex.registerTasks(listOf(task), emptyList())
        ex.start()
        task.nextFrame()
        return task
    }

    /** Both portrait boxes painted over: the column unreadable, the world HUD still there. */
    private fun blankPortraits(t: Fight) {
        val f = capture.frame.clone()
        for (slot in 0..1) {
            val b = MobileHud.portraitBox(t, slot)
            Imgproc.rectangle(
                f, Point(b.x.toDouble(), b.y.toDouble()), Point((b.x + b.width).toDouble(), (b.y + b.height).toDouble()),
                Scalar(40.0, 40.0, 40.0), -1,
            )
        }
        capture.frame = f
        t.nextFrame()
    }

    @Test
    fun theMembersFoundAgainAfterAResetAreLoaded() {
        val task = fight()
        val team = task.scene.team
        team.members += MobileTeam.Member("char_iuno", 0.93)
        team.members += MobileTeam.Member("char_verina", 0.92)
        team.members += MobileTeam.Member("Augusta", 0.87)
        task.syncCharsWithTeam(currentIndex = 0)
        // "never shows a portrait: re-identifying the team", then "party changed [], updating chars"
        team.reset()
        task.syncCharsWithTeam(currentIndex = -1)
        assertEquals(listOf(null, null), task.chars.toList())

        // the tracker names the members again from the portraits
        val deadline = System.currentTimeMillis() + 5000
        while (task.chars.size < 3 && System.currentTimeMillis() < deadline) {
            task.nextFrame()
            task.inTeam()
            Thread.sleep(50)
        }
        assertTrue(task.chars.any { it is Augusta }, "Augusta loaded again: ${task.chars}")
        assertTrue(task.chars.any { it?.charName == "char_verina" }, "Verina loaded again: ${task.chars}")
        val current = assertNotNull(task.getCurrentChar(), "a character for the member on the field: ${task.chars}")
        assertEquals("unknown", current.charName, "Iuno, not named again yet")
    }

    @Test
    fun withNoPortraitReadableTheCurrentCharacterFightsOn() {
        val task = fight()
        val team = task.scene.team
        team.members += MobileTeam.Member("char_iuno", 0.93)
        team.members += MobileTeam.Member("char_verina", 0.92)
        team.members += MobileTeam.Member("Augusta", 0.87)
        task.syncCharsWithTeam(currentIndex = 2) // Augusta on the field, right after her majesty
        val augusta = task.chars[2]!!
        blankPortraits(task)
        val start = System.nanoTime()

        task.switchNextChar(augusta) // tapped at nothing for 1 s, reset the team, then ran until "failed switch chars"

        val seconds = (System.nanoTime() - start) / 1e9
        assertTrue(seconds >= BaseCombatTask.SWITCH_UNREADABLE_GIVE_UP, "tried to switch first ($seconds s)")
        assertTrue(seconds < 4.0, "gave up the switch after $seconds s")
        assertSame(augusta, task.getCurrentChar(), "Augusta is still the one fighting")
        assertEquals(listOf("char_iuno", "char_verina", "Augusta"), team.members.map { it.name }, "no team reset")
        // the portraits are at x 2740-2940, y 280-630 on the display: nothing tapped there, the attack button was
        val column = taps.filter { (x, y) -> x in 2700f..2980f && y in 260f..650f }
        assertTrue(column.isEmpty(), "no taps on the unreadable portraits: $column")
        assertTrue(taps.isNotEmpty(), "attacked meanwhile")
    }

    @Test
    fun rightAfterAugustasMajestyTheGameShowsNoPortraits() {
        // A frame 1 s after Augusta's majesty: the game swaps the HUD for her finisher (no portraits, no skill buttons
        // but one big attack button), so no one can be switched in for a while
        val task = fight("mteam_augusta_majesty.png")
        val team = task.scene.team
        team.members += MobileTeam.Member("Augusta", 0.99)
        team.members += MobileTeam.Member("char_iuno", 0.95)
        team.members += MobileTeam.Member("char_verina", 0.92)
        task.syncCharsWithTeam(currentIndex = 0)
        val augusta = task.chars[0]!!
        assertTrue(MobileHud.hudVisible(task), "still the world HUD (in a fight)")
        assertTrue(!team.anyMemberVisible(task), "no portrait")
        val start = System.nanoTime()

        task.switchNextChar(augusta)

        val seconds = (System.nanoTime() - start) / 1e9
        assertTrue(seconds in BaseCombatTask.SWITCH_UNREADABLE_GIVE_UP..4.0, "gave up the switch after $seconds s")
        assertSame(augusta, task.getCurrentChar(), "Augusta fights on")
        assertEquals(listOf("Augusta", "char_iuno", "char_verina"), team.members.map { it.name }, "no team reset")
    }
}
