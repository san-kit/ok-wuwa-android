package com.okww.android.ui

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MarkupLogicTest {
    @Test
    fun nameValidation() {
        val owners = mapOf("a" to "0.png", "b" to "1.png")
        assertEquals("Name required", MarkupLogic.validateName("  ", "", owners))
        assertEquals("Already exists in '0.png'", MarkupLogic.validateName("a", "", owners))
        assertNull(MarkupLogic.validateName("a", "a", owners)) // editing keeps its own name
        assertNull(MarkupLogic.validateName(" c ", "", owners))
        assertTrue(MarkupLogic.validateName("x/y", "", owners) != null)

        val boxes = listOf(EditBox(1, "p", 0.0, 0.0, 5.0, 5.0), EditBox(2, "q", 0.0, 0.0, 5.0, 5.0))
        val o = MarkupLogic.ownersFor(mapOf("a" to "0.png", "old" to "2.png"), "2.png", boxes, editingId = 2)
        assertEquals(mapOf("a" to "0.png", "p" to "2.png"), o)
    }

    @Test
    fun rectsAndHitTest() {
        assertArrayEquals(intArrayOf(10, 20, 30, 40), MarkupLogic.rectFrom(40.2, 60.0, 10.0, 19.8, 100, 100))
        assertArrayEquals(intArrayOf(90, 0, 10, 10), MarkupLogic.rectFrom(90.0, -5.0, 120.0, 10.0, 100, 100))
        assertNull(MarkupLogic.rectFrom(1.0, 1.0, 3.0, 50.0, 100, 100))
        val big = EditBox(1, "big", 0.0, 0.0, 100.0, 100.0)
        val small = EditBox(2, "small", 40.0, 40.0, 10.0, 10.0)
        assertEquals(small, MarkupLogic.hitTest(listOf(big, small), 45.0, 45.0))
        assertEquals(big, MarkupLogic.hitTest(listOf(big, small), 10.0, 45.0))
        assertNull(MarkupLogic.hitTest(listOf(small), 60.0, 60.0))
        assertEquals(small, MarkupLogic.hitTest(listOf(small), 52.0, 45.0, slop = 3.0))
    }

    @Test
    fun colorsAndSearch() {
        val colors = (1..8).map { MarkupLogic.boxColorArgb(it) }
        assertEquals(colors.size, colors.toSet().size)
        assertTrue(colors.all { (it ushr 24) == 0xFF })
        assertEquals(0xFFFF0000.toInt(), MarkupLogic.hsvToArgb(0.0, 1.0, 1.0))
        assertEquals(0xFF00FF00.toInt(), MarkupLogic.hsvToArgb(1.0 / 3, 1.0, 1.0))
        assertTrue(MarkupLogic.matchesSearch("3.png", listOf("btn_ok"), "BTN"))
        assertTrue(MarkupLogic.matchesSearch("3.png", listOf("btn_ok"), "3."))
        assertTrue(!MarkupLogic.matchesSearch("3.png", listOf("btn_ok"), "zzz"))
    }

    @Test
    fun viewport() {
        // 2376x1080 frame in a 1188x800 canvas: fit by width, centred vertically
        val v = Viewport.fit(1188f, 800f, 2376, 1080)
        assertEquals(0.5f, v.scale, 1e-6f)
        assertEquals(0f, v.ox, 1e-4f)
        assertEquals(130f, v.oy, 1e-4f)
        assertEquals(100f, v.toImageX(50f), 1e-4f)
        // zooming around a point keeps that image point under it
        val z = Viewport.transform(v, 594f, 400f, 2f, 0f, 0f, 1188f, 800f, 2376, 1080)
        assertEquals(1f, z.scale, 1e-6f)
        assertEquals(v.toImageX(594f), z.toImageX(594f), 1e-3f)
        // never smaller than fit, never panned off the image
        val out = Viewport.transform(v, 0f, 0f, 0.1f, 5000f, 5000f, 1188f, 800f, 2376, 1080)
        assertEquals(v, out)
        val panned = Viewport.clamp(z.copy(ox = 300f), 1188f, 800f, 2376, 1080)
        assertEquals(0f, panned.ox, 1e-4f)
        assertNotEquals(z, panned)
    }

    @Test
    fun sameBoxes() {
        val a = listOf(EditBox(1, "a", 1.0, 2.0, 3.0, 4.0))
        assertTrue(MarkupLogic.sameBoxes(a, listOf(EditBox(7, "a", 1.0, 2.0, 3.0, 4.0))))
        assertTrue(!MarkupLogic.sameBoxes(a, listOf(EditBox(1, "b", 1.0, 2.0, 3.0, 4.0))))
    }
}
