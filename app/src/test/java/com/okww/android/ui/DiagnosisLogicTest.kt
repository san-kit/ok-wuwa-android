package com.okww.android.ui

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DiagnosisLogicTest {
    private val json = Json.parseToJsonElement(
        """
        {"dir":"/data/local/tmp/okww/screenshots","shots":[
          {"stem":"2024-05-01_12-00-00-000_ocr","title":"ocr","folder":"","time":3000,
           "files":{"original":"2024-05-01_12-00-00-000_ocr_original.png","boxed":"2024-05-01_12-00-00-000_ocr_boxed.png"}},
          {"stem":"log/2024-05-01_11-00-00-000_log_error","title":"log_error","folder":"log","time":2000,
           "files":{"original":"log/2024-05-01_11-00-00-000_log_error_original.png"}},
          {"stem":"broken","files":{}},
          {"stem":"boxed_only","time":1000,"files":{"boxed":"boxed_only_boxed.png"}}
        ]}
        """
    )

    @Test
    fun parsesShots() {
        val shots = DiagnosisLogic.parseShots(json)
        assertEquals(listOf("2024-05-01_12-00-00-000_ocr", "log/2024-05-01_11-00-00-000_log_error", "boxed_only"), shots.map { it.stem })
        val ocr = shots[0]
        assertTrue(ocr.hasBoxes)
        assertEquals("2024-05-01_12-00-00-000_ocr_boxed.png", ocr.path(true))
        assertEquals("2024-05-01_12-00-00-000_ocr_original.png", ocr.path(false))
        val log = shots[1]
        assertFalse(log.hasBoxes)
        assertEquals("log", log.folder)
        assertEquals("log_error", log.title)
        assertEquals(log.original, log.path(true))
        assertEquals("boxed_only_boxed.png", shots[2].path(false))
        assertFalse(shots[2].hasBoxes)
        assertEquals("boxed_only", shots[2].title)
        assertTrue(DiagnosisLogic.parseShots(Json.parseToJsonElement("{}")).isEmpty())
    }

    @Test
    fun signatureChangesOnRewrite() {
        val shots = DiagnosisLogic.parseShots(json)
        assertEquals(DiagnosisLogic.signature(shots), DiagnosisLogic.signature(shots.toList()))
        assertNotEquals(DiagnosisLogic.signature(shots), DiagnosisLogic.signature(listOf(shots[0].copy(time = 9)) + shots.drop(1)))
        assertNotEquals(DiagnosisLogic.signature(shots), DiagnosisLogic.signature(listOf(shots[0].copy(boxed = null)) + shots.drop(1)))
    }

    @Test
    fun stemOfFile() {
        assertEquals("log/2024_x", DiagnosisLogic.stemOf("log/2024_x_original.png"))
        assertEquals("2024_ocr", DiagnosisLogic.stemOf("2024_ocr_boxed.png"))
        assertEquals("legacy", DiagnosisLogic.stemOf("legacy.png"))
    }

    @Test
    fun selectionFollowsNewestUnlessOlderPicked() {
        val shots = DiagnosisLogic.parseShots(json)
        val newer = listOf(shots[0].copy(stem = "new")) + shots
        assertNull(DiagnosisLogic.nextSelection("x", shots, emptyList()))
        assertEquals("new", DiagnosisLogic.nextSelection(null, emptyList(), newer))
        assertEquals("new", DiagnosisLogic.nextSelection(shots[0].stem, shots, newer)) // was on the newest: follow
        assertEquals(shots[1].stem, DiagnosisLogic.nextSelection(shots[1].stem, shots, newer)) // older picked: keep
        assertEquals("new", DiagnosisLogic.nextSelection("gone", shots, newer)) // vanished: newest
    }

    @Test
    fun toastsAndErrors() {
        assertEquals("No text found", DiagnosisLogic.ocrToast(emptyList()))
        assertEquals("Start, Quit", DiagnosisLogic.ocrToast(listOf("Start", "Quit")))
        assertEquals(200, DiagnosisLogic.ocrToast(List(100) { "abcdef" }).length)
        assertEquals("Capture failed: No frame from the screen capture yet. Is the engine capturing?", DiagnosisLogic.friendlyError("Capture", "no frame"))
        assertEquals("OCR failed: OCR is not available (the model is not loaded).", DiagnosisLogic.friendlyError("OCR", "OCR unavailable"))
        assertEquals("OCR failed: boom", DiagnosisLogic.friendlyError("OCR", "boom"))
        assertTrue(Regex("\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2}").matches(DiagnosisLogic.timeText(System.currentTimeMillis())))
    }
}
