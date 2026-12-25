package com.okww.android.ui

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** One saved screenshot of `diagnosis.shots`: its `_original` file and, when boxes were drawn, `_boxed`. */
internal data class DiagShot(
    val stem: String,
    val title: String,
    val folder: String,
    val time: Long,
    val original: String?,
    val boxed: String?,
) {
    val hasBoxes: Boolean get() = boxed != null && original != null

    /** File shown for the "Boxes" ([boxes] = true) or "Original" tab, falling back to whichever exists. */
    fun path(boxes: Boolean): String? = (if (boxes) boxed ?: original else original ?: boxed)
}

/** Pure helpers of the Diagnosis page (port of ok-script's `diagnosis_page.py`), kept free of Android types. */
internal object DiagnosisLogic {
    const val MAX_SHOTS = 200
    const val REFRESH_MS = 2000L
    const val RESULT_TOAST_LENGTH = 200

    private val SUFFIX = Regex("_(original|boxed)\\.png$", RegexOption.IGNORE_CASE)

    fun parseShots(data: JsonElement): List<DiagShot> =
        (data.jsonObject["shots"]?.jsonArray ?: return emptyList()).mapNotNull { e ->
            val o = e as? JsonObject ?: return@mapNotNull null
            val files = o["files"] as? JsonObject
            val stem = o.str("stem") ?: return@mapNotNull null
            DiagShot(
                stem = stem,
                title = o.str("title") ?: stem.substringAfterLast('/'),
                folder = o.str("folder").orEmpty(),
                time = (o["time"] as? JsonPrimitive)?.longOrNull ?: 0L,
                original = files?.str("original"),
                boxed = files?.str("boxed"),
            ).takeIf { it.original != null || it.boxed != null }
        }

    /** Changes when a screenshot is added, removed or rewritten (ok-script compares the same tuple). */
    fun signature(shots: List<DiagShot>): List<Any> = shots.map { listOf(it.stem, it.time, it.original != null, it.boxed != null) }

    /** Stem of a saved file (`log/<stamp>_x_original.png` → `log/<stamp>_x`). */
    fun stemOf(file: String): String = SUFFIX.find(file)?.let { file.substring(0, it.range.first) } ?: file.removeSuffix(".png")

    /**
     * The screenshot to select after a refresh: new screenshots are followed unless an older one was picked
     * ([previous] not the newest of [previousShots]); a vanished selection falls back to the newest.
     */
    fun nextSelection(previous: String?, previousShots: List<DiagShot>, shots: List<DiagShot>): String? {
        if (shots.isEmpty()) return null
        val follow = previous == null || previousShots.firstOrNull()?.stem == previous
        if (follow) return shots.first().stem
        return shots.firstOrNull { it.stem == previous }?.stem ?: shots.first().stem
    }

    /** OCR result toast: the found texts (first 200 chars) or "No text found". */
    fun ocrToast(texts: List<String>): String = texts.joinToString(", ").take(RESULT_TOAST_LENGTH).ifEmpty { "No text found" }

    fun timeText(ms: Long): String = SimpleDateFormat("MM-dd HH:mm:ss", Locale.US).format(Date(ms))

    /** Engine errors in words a user understands. */
    fun friendlyError(action: String, message: String?): String {
        val m = message.orEmpty()
        val why = when {
            m.equals("no frame", true) -> "No frame from the screen capture yet. Is the engine capturing?"
            m.equals("OCR unavailable", true) -> "OCR is not available (the model is not loaded)."
            m.contains("Not connected", true) || m.equals("Disconnected", true) -> "Not connected to the engine."
            m.contains("did not answer", true) -> "The engine did not answer in time."
            m.isBlank() -> "Unknown error."
            else -> m
        }
        return "$action failed: $why"
    }

    private fun JsonObject.str(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull
}
