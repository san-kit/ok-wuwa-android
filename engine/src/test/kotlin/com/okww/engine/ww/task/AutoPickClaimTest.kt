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
import org.opencv.core.Mat
import org.opencv.imgcodecs.Imgcodecs
import java.io.File
import java.nio.file.Files
import java.util.Collections
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Auto Pick in a Boss Challenge arena after the fight: the reward entry reads "Claim Rewards" (one OCR line), the
 * black list's "Claim" only matched the exact text, and the three F presses opened "Claiming rewards will consume 60
 * Waveplates" (its Confirm sits where a later tap could land).
 */
class AutoPickClaimTest {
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

        // Display px (3168x1440) of the dialog's buttons on the phone.
        fun inCancel(x: Float, y: Float) = x in 936f..1399f && y in 859f..936f
        fun inConfirm(x: Float, y: Float) = x in 1755f..2223f && y in 859f..936f
    }

    private fun load(name: String): Mat {
        nu.pattern.OpenCV.loadLocally()
        val m = Imgcodecs.imread("engine/src/test/resources/ocr/$name", Imgcodecs.IMREAD_COLOR)
        assertTrue(!m.empty(), "cannot read $name")
        return m
    }

    /** The game: the entry until a tap opens the dialog; Cancel closes it, Confirm would spend the Waveplates. */
    private inner class Game(val entry: Mat, val dialog: Mat) : CaptureSource {
        @Volatile var dialogOpen = false
        @Volatile var confirmed = false
        override fun nextFrame(afterNanos: Long, timeoutMs: Long): Mat = (if (dialogOpen) dialog else entry).clone()
        fun tap(x: Float, y: Float) {
            if (!dialogOpen) dialogOpen = true
            else if (inConfirm(x, y)) confirmed = true
            else if (inCancel(x, y)) dialogOpen = false
        }
        fun back() { if (dialogOpen) dialogOpen = false }
    }

    private val downs: MutableList<Pair<Float, Float>> = Collections.synchronizedList(ArrayList())
    private var game: Game? = null

    private val touch = object : TouchDevice {
        override val displayWidth = 3168
        override val displayHeight = 1440
        override fun down(id: Int, x: Float, y: Float): Boolean { downs += x to y; game?.tap(x, y); return true }
        override fun move(id: Int, x: Float, y: Float) = true
        override fun up(id: Int) = true
        override fun cancelAll() {}
        override fun key(keyCode: Int, down: Boolean): Boolean { if (keyCode == 4 && !down) game?.back(); return true }
    }

    private val dir = Files.createTempDirectory("okww-pick").toFile()
    private var executor: TaskExecutor? = null

    @AfterTest
    fun cleanup() {
        executor?.stop()
        dir.deleteRecursively()
    }

    private fun task(blackList: List<String>? = null): AutoPickTask {
        val g = Game(load("mpick_claim_entry.png"), load("mpick_claim_dialog.png"))
        game = g
        val global = GlobalConfig(File(dir, "configs"))
        for (o in WWGame.globalOptions()) global.register(o)
        val interaction = MobileInteraction(touch)
        val featureSet = FeatureSet(
            listOf(DirTemplateSource(File("app/src/main/assets/templates"))),
            defaultHorizontalVariance = 0.002, defaultVerticalVariance = 0.002, defaultThreshold = 0.8,
            featureProcessor = WWGame::processFeature, hcenterFeatures = WWGame.hcenterFeatures, vcenterFeatures = WWGame.vcenterFeatures,
        )
        WWGame.applyLayout(global, interaction, featureSet, 3168)
        val ex = TaskExecutor(g, interaction, featureSet, { recognizer }, { null }, global, File(dir, "configs"), null, object : EngineHost {})
        executor = ex
        val pick = AutoPickTask()
        val combat = AutoCombatTask()
        ex.registerTasks(emptyList(), listOf(pick, combat))
        // the test drives the trigger itself
        pick.disable(); combat.disable()
        if (blackList != null) pick.config["Pick Up Black List"] = blackList
        ex.start()
        pick.nextFrame()
        return pick
    }

    @Test
    fun theBlackListStopsTheClaimRewardsEntry() {
        val pick = task()
        assertNotNull(pick.findInteractIcon(), "the Claim Rewards entry")
        assertNull(pick.findFWithText(listOf("Claim")), "upstream's exact match misses \"Claim Rewards\"")
        assertNotNull(pick.findFWithText(pick.blackListMatch(listOf("Claim"))), "contained in \"Claim Rewards\"")

        assertEquals(false, pick.run(), "black-listed entry")
        assertTrue(downs.isEmpty(), "no F press: $downs")
        assertTrue(!game!!.dialogOpen)
    }

    @Test
    fun aClaimDialogOpenedByAutoPickIsCancelled() {
        // e.g. the user cleared the black list, or the entry's text was not readable yet
        val pick = task(blackList = emptyList())
        assertNull(pick.hasClaim(), "no dialog yet")

        assertEquals(true, pick.run(), "F pressed")
        assertTrue(game!!.dialogOpen, "the claim dialog opened")
        assertNotNull(pick.hasClaim(), "the dialog is recognized on the phone")

        assertEquals(false, pick.run(), "the next run cancels it")
        assertTrue(!game!!.dialogOpen, "dialog closed, taps: $downs")
        assertTrue(downs.any { inCancel(it.first, it.second) }, "Cancel tapped: $downs")
        assertTrue(!game!!.confirmed && downs.none { inConfirm(it.first, it.second) }, "never Confirm: $downs")
    }

    @Test
    fun blackListEntriesMatchInsideLongerText() {
        val m = AutoPickTask().blackListMatch(listOf("开始合成", "领取奖励", "Claim", "合成台", "开始烹饪"))
        for (s in listOf("Claim Rewards", "Claim", "claim rewards", "领取奖励", "合成台·一")) {
            assertTrue(m.any { it.containsMatchIn(s) }, s)
        }
        for (s in listOf("Absorb", "Iris", "吸收", "Pick up")) {
            assertTrue(m.none { it.containsMatchIn(s) }, s)
        }
    }
}
