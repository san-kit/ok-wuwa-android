package com.okww.engine.ww.chars

import com.okww.engine.core.FeatureSet
import com.okww.engine.task.CaptureSource
import com.okww.engine.task.ConfigOption
import com.okww.engine.task.EngineHost
import com.okww.engine.task.GlobalConfig
import com.okww.engine.task.Interaction
import com.okww.engine.task.TaskExecutor
import com.okww.engine.ww.WWGame
import com.okww.engine.ww.combat.BaseCombatTask
import org.opencv.core.Mat
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Instantiates every set-3 character through its [CharConstructor] (as CharFactory does) to catch Kotlin init-order
 * crashes (open getCharType/getBuffTime called from BaseChar's constructor), and checks name / role / buff time.
 * No device: the executor gets inert capture/input stubs and is never started.
 */
class CharRegistry3Test {
    private class NoCapture : CaptureSource {
        override fun nextFrame(afterNanos: Long, timeoutMs: Long): Mat? = null
    }

    private class NoInput : Interaction {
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

    private fun newTask(charOptions: Map<String, Any?> = emptyMap()): BaseCombatTask {
        val globalConfig = GlobalConfig(null)
        val defaults = linkedMapOf<String, Any?>("Iuno C6" to false, "Roccia C6" to false, "Chisa DPS" to false, "Suoming DPS" to false)
        val charConfig = globalConfig.register(ConfigOption(WWGame.CHAR_OPTION, defaults))
        for ((k, v) in charOptions) charConfig[k] = v
        val executor = TaskExecutor(
            NoCapture(), NoInput(), FeatureSet(emptyList()), { null }, { null }, globalConfig, null, null,
            object : EngineHost {},
        )
        val task = BaseCombatTask()
        task.attachForProbe(executor)
        return task
    }

    private val registry: Map<String, CharClass> = linkedMapOf<String, CharClass>().also { CharRegistry3.register(it) }

    private fun infoFor(className: String): CharInfo =
        CharFactory.charDict.values.first { it.className == className }

    private fun create(task: BaseCombatTask, className: String, index: Int = 0): BaseChar {
        val info = infoFor(className)
        return registry.getValue(className).create(
            task, index, info.canonicalName, 0.95, info.ringIndex, info.charType, info.buffTime
        )
    }

    @Test
    fun registersAllSet3Characters() {
        val expected = listOf(
            "Phoebe", "Phrolova", "Qingxiao", "Qiuyuan", "Rebecca", "Roccia", "Rover", "Sanhua", "ShoreKeeper",
            "Suisui", "Suoming", "Taoqi", "Verina", "Xiangliyao", "Xigelika", "YangYangSp", "Yangyang", "Yinlin",
            "Youhu", "Yuanwu", "Zani", "Zhezhi",
        )
        assertEquals(expected.toSet(), registry.keys)
        for (name in expected) {
            // every key is a class name of CharFactory's table
            infoFor(name)
            assertEquals(name, registry.getValue(name).cls.simpleName)
        }
    }

    @Test
    fun constructsEveryCharacterThroughItsConstructor() {
        val task = newTask()
        for ((className, charClass) in registry) {
            val info = infoFor(className)
            val char = create(task, className)
            assertSame(charClass.cls, char.javaClass, className)
            assertEquals(className, char.name, className)
            assertEquals(info.canonicalName, char.charName, className)
            assertEquals(info.ringIndex, char.ringIndex, className)
            val expectedType = when (className) {
                "Roccia", "Suoming" -> CharType.SUB_DPS // config option off
                "Rover" -> CharType.SUB_DPS // form unknown before the first ring read
                else -> info.charType
            }
            assertEquals(expectedType, char.charType, className)
            assertEquals(info.buffTime, char.buffTime, className)
            val expectedCheckF = when (className) {
                "Rebecca", "Zani" -> false
                "ShoreKeeper" -> true
                else -> !char.isHealer
            }
            assertEquals(expectedCheckF, char.checkFOnSwitch, className)
            // smoke: state reset and switch priority work right after construction
            char.resetState()
            char.getSwitchPriority(currentChar = null, hasIntro = false, targetLowCon = false)
        }
    }

    @Test
    fun subclassInitialValues() {
        val task = newTask()
        assertEquals(false, create(task, "Rebecca").checkFOnSwitch)
        assertEquals(false, create(task, "Zani").checkFOnSwitch)
        assertEquals(1.42, create(task, "Zani").introMotionFreezeDuration)
        assertEquals(true, create(task, "ShoreKeeper").checkFOnSwitch)
        assertEquals(-1.0, create(task, "Phrolova").lastLiberation)
        val rover = create(task, "Rover") as Rover
        assertEquals(-1, rover._lastKnownForm)
        assertEquals("Rover", rover.toString())
        val sp = create(task, "YangYangSp")
        assertEquals("Yangyang: Xuanling", sp.toString())
        assertEquals("Yangyang: Xuanling", sp.displayName)
    }

    @Test
    fun roverRoleFollowsForm() {
        val task = newTask()
        val rover = Rover(task, 0, "char_rover", 1.0, Elements.SPECTRO, CharType.MAIN_DPS, null)
        assertEquals(CharType.MAIN_DPS, rover.charType)
        assertEquals("Rover: Spectro", rover.toString())
        rover.resetState() // remembers SPECTRO, ring_index -> -1
        assertEquals(-1, rover.ringIndex)
        assertEquals(Elements.SPECTRO, rover._lastKnownForm)
        assertEquals(CharType.MAIN_DPS, rover.charType)
        val electro = Rover(task, 1, "char_rover", 1.0, Elements.ELECTRIC, CharType.MAIN_DPS, null)
        assertEquals(CharType.SUB_DPS, electro.charType)
    }

    @Test
    fun configDrivenRoles() {
        val task = newTask(mapOf("Roccia C6" to true, "Suoming DPS" to true))
        assertEquals(CharType.MAIN_DPS, create(task, "Roccia").charType)
        val suoming = create(task, "Suoming")
        assertEquals(CharType.MAIN_DPS, suoming.charType)
        assertEquals(getDefaultBuffTime(CharType.MAIN_DPS), suoming.buffTime)
        assertTrue(suoming.isMainDps)
    }
}
