package com.okww.android.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TaskMatcherTest {
    private val tasks = listOf(
        TaskInfo("DailyTask", "📅 Daily Task"),
        TaskInfo("FarmEchoTask", "🌀 Farm 4C Echo in Dungeon/World"),
        TaskInfo("TacetTask", "🌊 Tacet Suppression"),
        TaskInfo("ForgeryTask", "⚒️ Forgery Challenge"),
        TaskInfo("MergeEchoTask", "♻️ Merge Discarded Echoes"),
        TaskInfo("script:my_task", "My Task"),
        TaskInfo("AutoCombatTask", "⚔️ Auto Combat", type = "trigger"),
    )

    private fun found(q: String) = (TaskMatcher.find(tasks, q) as TaskMatcher.Result.Found).task.id
    private fun error(q: String) = (TaskMatcher.find(tasks, q) as TaskMatcher.Result.Error).message

    @Test
    fun classNamesAndModulePaths() {
        assertEquals("DailyTask", found("DailyTask"))
        assertEquals("DailyTask", found("dailytask"))
        assertEquals("TacetTask", found("src.task.TacetTask"))
    }

    @Test
    fun namesExactThenPartial() {
        assertEquals("DailyTask", found("📅 Daily Task"))
        assertEquals("DailyTask", found("daily task"))
        assertEquals("ForgeryTask", found("forgery"))
        assertEquals("script:my_task", found("My Task"))
        // "echo" is in two tasks
        assertTrue(error("echo"), error("echo").startsWith("Multiple tasks matched \"echo\": FarmEchoTask, MergeEchoTask"))
    }

    @Test
    fun numbersAreOneTimeTaskPositions() {
        assertEquals("DailyTask", found("1"))
        assertEquals("TacetTask", found("3"))
        assertEquals("There is no one-time task number 9 (1 to 6)", error("9"))
        assertEquals("There is no one-time task number 0 (1 to 6)", error("0"))
    }

    @Test
    fun triggersAndUnknown() {
        assertEquals("⚔️ Auto Combat is a trigger task: enable it on the Triggers page", error("AutoCombatTask"))
        assertEquals("Task not found: Garden", error("Garden"))
        assertEquals("Task name is required", error("  "))
    }
}
