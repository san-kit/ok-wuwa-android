package com.okww.engine.ww.chars

import com.okww.engine.core.FeatureSet
import com.okww.engine.task.CaptureSource
import com.okww.engine.task.EngineHost
import com.okww.engine.task.GlobalConfig
import com.okww.engine.task.Interaction
import com.okww.engine.task.TaskExecutor
import com.okww.engine.ww.WWGame
import com.okww.engine.ww.combat.BaseCombatTask
import org.opencv.core.Mat
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Instantiates every class of [CharRegistry2] through its [CharConstructor] (catches init-order crashes such as
 * overrides of getCharType/getBuffTime reading uninitialised subclass state) and checks name / role / buff time.
 * The task is attached to a [TaskExecutor] with no-op device stubs (no frames, no input); nothing is run.
 */
class CharRegistry2Test {
    private object NoCapture : CaptureSource {
        override fun nextFrame(afterNanos: Long, timeoutMs: Long): Mat? = null
    }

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

    private fun newTask(): Pair<BaseCombatTask, GlobalConfig> {
        val gc = GlobalConfig(null)
        WWGame.globalOptions().forEach { gc.register(it) }
        val executor = TaskExecutor(
            NoCapture, NoInput, FeatureSet(emptyList()), { null }, { null }, gc, null, null, object : EngineHost {},
        )
        val task = BaseCombatTask()
        executor.registerTasks(listOf(task), emptyList())
        return task to gc
    }

    private val classes = linkedMapOf<String, CharClass>().also { CharRegistry2.register(it) }

    @Test
    fun registersAllBatch2Characters() {
        val expected = listOf(
            "Douling", "Encore", "Galbrena", "Hiyuki", "Hsin", "Iuno", "Jianxin", "JingRan", "Jinhsi", "Jiyan", "Lily",
            "Lingyang", "Linnai", "Lucilla", "Lucy", "Luhesi", "Lumi", "Lupa", "Mornye", "Mortefi",
        )
        assertEquals(expected, classes.keys.toList())
        val tableClasses = CharFactory.charDict.values.map { it.className }.toSet()
        for (name in expected) assertTrue(name in tableClasses, "$name missing in CharFactory table")
    }

    @Test
    fun constructsEveryCharacter() {
        val (task, _) = newTask()
        for ((className, cc) in classes) {
            val info = CharFactory.charDict.values.first { it.className == className }
            val char = cc.create(task, 1, info.canonicalName, 0.95, info.ringIndex, info.charType, info.buffTime)
            assertTrue(cc.cls.isInstance(char), className)
            assertEquals(className, char.name)
            assertEquals(className, char.toString())
            assertEquals(info.canonicalName, char.charName)
            assertEquals(1, char.index)
            assertEquals(info.ringIndex, char.ringIndex)
            assertEquals(info.charType, char.charType, className)
            assertEquals(info.buffTime, char.buffTime, className)
            val checkF = if (className == "Lupa") false else !char.isHealer
            assertEquals(checkF, char.checkFOnSwitch, className)
            // The open members used by the switch selector must work on a freshly built character.
            char.resetState()
        }
    }

    @Test
    fun iunoC6RoleOverride() {
        val (task, gc) = newTask()
        val info = CharFactory.charDict.values.first { it.className == "Iuno" }
        val create = classes.getValue("Iuno").create
        val normal = create(task, 0, info.canonicalName, 1.0, info.ringIndex, info.charType, info.buffTime)
        assertEquals(CharType.SUB_DPS, normal.charType)
        gc.get(WWGame.CHAR_OPTION)["Iuno C6"] = true
        val c6 = create(task, 0, info.canonicalName, 1.0, info.ringIndex, info.charType, info.buffTime)
        assertEquals(CharType.MAIN_DPS, c6.charType)
        assertEquals(getDefaultBuffTime(CharType.MAIN_DPS), c6.buffTime)
        assertEquals(true, c6.checkFOnSwitch)
    }
}
