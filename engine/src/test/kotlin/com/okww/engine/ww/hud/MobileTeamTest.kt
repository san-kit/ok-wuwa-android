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
import org.opencv.core.Point
import org.opencv.core.Scalar
import org.opencv.imgcodecs.Imgcodecs
import org.opencv.imgproc.Imgproc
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
 * The party tracker with a downed member, on frames of a boss fight (Verina downed, her off-field portrait greyscale).
 * The tracker used to lose her portrait, could not switch to her and reset the team mid-fight ("never shows a
 * portrait"). Fixtures: the right edge of the frame only.
 */
class MobileTeamTest {
    private class FrameCapture(@Volatile var frame: Mat) : CaptureSource {
        override fun nextFrame(afterNanos: Long, timeoutMs: Long): Mat = frame.clone()
    }

    private var capture: FrameCapture? = null

    /** The same frame with both portrait boxes painted over: the column unreadable, the world HUD still there. */
    private fun blankPortraits(t: BaseTask) {
        val f = capture!!.frame.clone()
        for (slot in 0..1) {
            val b = MobileHud.portraitBox(t, slot)
            Imgproc.rectangle(
                f, Point(b.x.toDouble(), b.y.toDouble()), Point((b.x + b.width).toDouble(), (b.y + b.height).toDouble()),
                Scalar(40.0, 40.0, 40.0), -1,
            )
        }
        capture!!.frame = f
        t.nextFrame()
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
        val cap = FrameCapture(frame)
        capture = cap
        val ex = TaskExecutor(cap, interaction, featureSet, { null }, { null }, global, File(dir, "configs"), null, object : EngineHost {})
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
    fun theMemberOnTheFieldAtTheStartIsNamedFromOneClearPortrait() {
        // Augusta was on the field when the tracker started (the unidentified member); after a switch Iuno is on the
        // field and Augusta's portrait shows (top) next to Verina's. Fights switch every second or two and read the
        // party rarely: three consecutive reads left the main DPS a generic character for most of a boss fight.
        val t = task("mteam_placeholder_augusta.png")
        val team = MobileTeam().apply {
            members += MobileTeam.Member("char_iuno", 0.93)
            members += MobileTeam.Member("char_verina", 0.92)
            members += MobileTeam.Member(null, 0.0)
        }
        val (hud, current, size) = team.update(t)
        assertTrue(hud, "world HUD")
        assertEquals("Augusta", team.members[2].name, "named in one update")
        assertEquals(0, current, "Iuno is on the field")
        assertEquals(3, size)
    }

    @Test
    fun aNewTeamThatKeptOneMemberIsReadAfterTheMenus() {
        // A new team that kept one member, after the team menu: the pair "known member + new portrait" was taken for
        // the unknown member's portrait, and a departed member stayed in the party for a whole fight.
        // Here: Verina and Encore known, the member on the field unknown; the new team shows Augusta next to Verina.
        val t = task("mteam_placeholder_augusta.png")
        val team = MobileTeam().apply {
            members += MobileTeam.Member("char_verina", 0.92)
            members += MobileTeam.Member("char_encore", 0.95)
            members += MobileTeam.Member(null, 0.0)
        }
        team.revalidate = true
        team.gapStart = System.currentTimeMillis() - 20_000 // the menus; the engine has not switched since
        val (hud, current, _) = team.update(t)
        assertTrue(hud, "world HUD")
        assertEquals(listOf("Augusta", "char_verina", null), team.members.map { it.name }, "the visible portraits are the new team")
        assertEquals(2, current, "the new member on the field is not known yet")
    }

    @Test
    fun theUnknownMembersPortraitAfterASwitchAroundAGapIsTheSameTeam() {
        // a cut-scene or a pause right around a switch: the unknown member's portrait shows next to a known member
        val t = task("mteam_placeholder_augusta.png")
        val team = MobileTeam().apply {
            members += MobileTeam.Member("char_iuno", 0.93)
            members += MobileTeam.Member("char_verina", 0.92)
            members += MobileTeam.Member(null, 0.0)
        }
        team.revalidate = true
        team.gapStart = System.currentTimeMillis() - 7_000
        team.expectSwitch(0) // the engine switched to Iuno
        assertEquals(0, team.update(t).second, "Iuno is on the field")
        assertEquals("char_iuno", team.members[0].name, "same team: ${team.members}")
        assertEquals("char_verina", team.members[1].name)
        assertTrue(team.members[2].name == null || team.members[2].name == "Augusta", "same team: ${team.members}")
    }

    @Test
    fun aStrangerNextToAFullKnownTeamIsNotTakenForTheMemberOnTheField() {
        // all three members known: a portrait that is none of them is not a placeholder to fill
        val t = task("mteam_placeholder_augusta.png")
        val team = team("char_iuno", "char_verina", "char_cartethyia")
        team.update(t)
        assertEquals(listOf("char_iuno", "char_verina", "char_cartethyia"), team.members.map { it.name }, "one read changes nothing")
    }

    @Test
    fun theRevivalItemPopupHidesTheHud() {
        // a downed member's portrait was tapped: the popup only dims the phone HUD (on PC it hides it)
        val t = task("mhud_revive_popup.png")
        assertTrue(MobileHud.revivePopup(t), "popup")
        assertFalse(MobileHud.hudVisible(t), "no world HUD under the popup")
        assertFalse(team("char_iuno", "char_verina", "Augusta").update(t).first, "not in team, like on PC")
    }

    @Test
    fun theWorldHudWithoutThePopup() {
        val t = task("mteam_placeholder_augusta.png")
        assertFalse(MobileHud.revivePopup(t))
        assertTrue(MobileHud.hudVisible(t))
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

    @Test
    fun unreadablePortraitsDoNotResetTheTeam() {
        // right after Augusta's majesty the portraits stay unreadable for ~8-11 s: six misses within a second reset the
        // team mid-fight, and the fight went on without characters
        val t = task("mteam_placeholder_augusta.png")
        val team = team("char_iuno", "char_verina", "Augusta")
        var now = 1_000_000L
        team.clock = { now }
        blankPortraits(t)
        assertTrue(team.update(t).first, "world HUD")
        assertFalse(team.anyMemberVisible(t), "no portrait readable")
        assertNull(team.portraitOf(t, 1), "Verina's portrait cannot be found")
        val version = team.version
        repeat(80) { team.portraitMissing(t, 1); now += 150 } // 12 s of misses
        assertEquals(listOf("char_iuno", "char_verina", "Augusta"), team.members.map { it.name }, "no reset")
        assertEquals(version, team.version)
    }

    @Test
    fun aMemberSeenRecentlyIsNoMisreadButOneNeverSeenIs() {
        // Iuno on the field, Augusta and Verina readable
        val t = task("mteam_placeholder_augusta.png")
        val team = team("char_iuno", "char_verina", "Augusta")
        var now = 1_000_000L
        team.clock = { now }
        assertEquals(0, team.update(t).second)
        assertTrue(team.anyMemberVisible(t))
        // Verina showed just now: misses for her are a passing effect, not a wrong member
        repeat(40) { team.portraitMissing(t, 1); now += 150 }
        assertEquals(listOf("char_iuno", "char_verina", "Augusta"), team.members.map { it.name }, "no reset")
        // a member not seen for long while the others are readable may be a misread: re-identified, after 3 s of misses
        team.members[1].name = "char_encore"
        now += 30_000
        val first = now
        var resetAt = -1L
        for (i in 0 until 40) {
            team.portraitMissing(t, 1)
            if (team.members.isEmpty()) {
                resetAt = now; break
            }
            now += 150
        }
        assertTrue(resetAt >= 0, "re-identified")
        assertTrue(resetAt - first >= MobileTeam.MISS_RESET_MS, "after ${resetAt - first} ms of misses")
    }
}
