package com.okww.android.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class CleanTaskNameTest {
    @Test
    fun stripsLeadingEmoji() {
        assertEquals("Daily Task", cleanTaskName("📅 Daily Task"))
        assertEquals("Forgery Challenge", cleanTaskName("⚒️ Forgery Challenge"))
        assertEquals("Skip Dialog during Quests", cleanTaskName("⏭️ Skip Dialog during Quests"))
        assertEquals("4.0 Livestream Code Redemption", cleanTaskName("🎁 4.0 Livestream Code Redemption"))
    }

    @Test
    fun keepsPlainNames() {
        listOf("Daily Task", "[Test] my script", "Diagnosis").forEach { assertEquals(it, cleanTaskName(it)) }
    }
}
