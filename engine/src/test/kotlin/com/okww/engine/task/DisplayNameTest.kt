package com.okww.engine.task

import kotlin.test.assertEquals
import kotlin.test.Test

class DisplayNameTest {
    @Test
    fun stripsTheEmojiOfEveryOriginalTaskName() {
        val names = mapOf(
            "📅 Daily Task" to "Daily Task",
            "🎁 4.0 Livestream Code Redemption" to "4.0 Livestream Code Redemption",
            "🌀 Farm 4C Echo in Dungeon/World" to "Farm 4C Echo in Dungeon/World",
            "🌙 Nightmare Nest Task" to "Nightmare Nest Task",
            "🌊 Tacet Suppression" to "Tacet Suppression",
            "⚒️ Forgery Challenge" to "Forgery Challenge",
            "🧪 Simulation Challenge" to "Simulation Challenge",
            "♻️ Merge Discarded Echoes" to "Merge Discarded Echoes",
            "🎡 Auto Weekly Garden" to "Auto Weekly Garden",
            "⚔️ Auto Combat" to "Auto Combat",
            "🌸 Auto Pick" to "Auto Pick",
            "🔑 Auto Login" to "Auto Login",
            "⏭️ Skip Dialog during Quests" to "Skip Dialog during Quests",
            "✈️ Fast Travel" to "Fast Travel",
        )
        names.forEach { (raw, clean) -> assertEquals(clean, stripLeadingSymbols(raw)) }
    }

    @Test
    fun keepsNamesWithoutALeadingSymbol() {
        listOf("Diagnosis", "[Test] my script", "4.0 codes", "dev: probe", "日常任务").forEach { assertEquals(it, stripLeadingSymbols(it)) }
        assertEquals("🎁", stripLeadingSymbols("🎁")) // nothing left: keep the original
        assertEquals("Family Task", stripLeadingSymbols("👨‍👩‍👧 Family Task")) // ZWJ sequence
    }
}
