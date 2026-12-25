package com.okww.engine.ww.chars

import com.okww.engine.core.DirTemplateSource
import com.okww.engine.core.FeatureSet
import com.okww.engine.task.CaptureSource
import com.okww.engine.task.EngineHost
import com.okww.engine.task.GlobalConfig
import com.okww.engine.task.Interaction
import com.okww.engine.task.TaskExecutor
import com.okww.engine.ww.WWGame
import com.okww.engine.ww.combat.BaseCombatTask
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.Scalar
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Instantiates every class of [CharRegistry1] through its [CharConstructor] against a BaseCombatTask attached to an
 * idle debug-mode executor (black 1920x1080 frames, the app's templates, no-op input), to catch init-order crashes.
 */
class CharRegistry1Test {
    private object NoInput : Interaction {
        override fun click(x: Int, y: Int, downTime: Double, key: String) {}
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

    private fun newTask(chisaDps: Boolean = false): BaseCombatTask {
        nu.pattern.OpenCV.loadLocally()
        val templates = File("app/src/main/assets/templates")
        assertTrue(templates.isDirectory, "templates not found in ${templates.absolutePath}")
        val featureSet = FeatureSet(
            listOf(DirTemplateSource(templates)), featureProcessor = WWGame::processFeature,
            hcenterFeatures = WWGame.hcenterFeatures,
        )
        val globalConfig = GlobalConfig(null)
        for (o in WWGame.globalOptions()) globalConfig.register(o)
        globalConfig.get(WWGame.CHAR_OPTION)["Chisa DPS"] = chisaDps
        val capture = object : CaptureSource {
            override fun nextFrame(afterNanos: Long, timeoutMs: Long): Mat = Mat(1080, 1920, CvType.CV_8UC3, Scalar(0.0, 0.0, 0.0))
        }
        val executor = TaskExecutor(
            capture = capture, interaction = NoInput, featureSet = featureSet, ocrProvider = { null },
            detectorProvider = { null }, globalConfig = globalConfig, configFolder = null, screenshotsFolder = null,
            host = object : EngineHost {},
        ).apply { debugMode = true }
        return BaseCombatTask().also { it.attachForProbe(executor) }
    }

    @Test
    fun constructsEveryRegisteredCharacter() {
        val task = newTask()
        val registry = linkedMapOf<String, CharClass>()
        CharRegistry1.register(registry)
        assertEquals(17, registry.size)
        val infos = CharFactory.charDict.values.associateBy { it.className }
        for ((className, cc) in registry) {
            val info = assertNotNull(infos[className], "$className is not in CharFactory's table")
            val char = cc.create(task, 1, info.canonicalName, 0.95, info.ringIndex, info.charType, info.buffTime)
            assertSame(cc.cls, char.javaClass, className)
            assertEquals(className, char.name)
            assertEquals(info.canonicalName, char.charName)
            assertEquals(info.charType, char.charType, className)
            assertEquals(info.buffTime, char.buffTime, className)
            assertEquals(1, char.index)
            val expectedCheckF = when (className) {
                "Brant" -> false
                "Cantarella" -> true
                else -> !char.isHealer
            }
            assertEquals(expectedCheckF, char.checkFOnSwitch, className)
            // switch priority without a team must not crash either
            char.getSwitchPriority(currentChar = null, hasIntro = false)
            char.resetState()
            println("$className -> ${char.charType} buff=${char.buffTime} intro=${char.introMotionFreezeDuration}")
        }
    }

    @Test
    fun specialFieldsAfterConstruction() {
        val task = newTask()
        assertEquals(0.73, Ciaccona(task, 0).introMotionFreezeDuration)
        val c = Cartethyia(task, 0)
        assertEquals(0.6, c.introMotionFreezeDuration)
        c.isCartethyia = false
        assertEquals(0.78, c.introMotionFreezeDuration)
        assertNotNull(c.sword3HalfMat)
        assertEquals(false, Brant(task, 0, charType = CharType.HEALER).checkFOnSwitch)
        assertEquals(true, Cantarella(task, 0, charType = CharType.HEALER).checkFOnSwitch)
    }

    @Test
    fun chisaDpsConfigDuringConstruction() {
        val task = newTask(chisaDps = true)
        val chisa = Chisa(task, 0, "char_chisa", charType = CharType.HEALER, buffTime = 20.0)
        assertEquals(CharType.MAIN_DPS, chisa.charType)
        assertEquals(14.0, chisa.buffTime)
        assertTrue(chisa.checkFOnSwitch)
        val support = Chisa(newTask(chisaDps = false), 0, "char_chisa", charType = CharType.HEALER, buffTime = 20.0)
        assertEquals(CharType.HEALER, support.charType)
        assertEquals(20.0, support.buffTime)
    }

    @Test
    fun forteStripeAnalysis() {
        nu.pattern.OpenCV.loadLocally()
        // 4 segments of 100 px; segments 0..2 carry vertical stripes with a period of 10 px (frequency 10).
        val mask = Mat.zeros(10, 400, CvType.CV_8UC1)
        for (x in 0 until 300) if (x % 10 < 5) for (y in 0 until 10) mask.put(y, x, 255.0)
        val (freq, _) = assertNotNull(forteFrequencyAmplitude(mask.colRange(0, 100)))
        assertEquals(10, freq)
        val forte = forteNumByColumns(mask, 4) { g ->
            val r = forteFrequencyAmplitude(g)
            r != null && (r.first in 9..11 || r.second >= 400.0)
        }
        assertEquals(3, forte)
    }
}
