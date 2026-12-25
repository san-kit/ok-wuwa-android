package com.okww.engine.app

import com.okww.engine.core.Box
import com.okww.engine.core.ImageUtil
import com.okww.engine.core.Log
import com.okww.engine.core.Screenshots
import com.okww.engine.task.TextRecognizer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import org.opencv.core.Mat
import org.opencv.imgproc.Imgproc
import java.io.File
import java.text.SimpleDateFormat
import java.util.Base64
import java.util.Date
import java.util.Locale

/**
 * `diagnosis.*` IPC commands: the app's Diagnosis page (port of ok-script's `ui/qt/debug/diagnosis_page.py`:
 * Capture Screenshot, OCR, Dump Threads and the recent screenshots viewer).
 *
 * [frame] returns the latest capture (caller releases it) or null; [ocr] the text recognizer or null.
 */
class DiagnosisCommands(
    val screenshotsFolder: File,
    val logsFolder: File,
    private val frame: () -> Mat?,
    private val ocr: () -> TextRecognizer?,
    /** Applied to a frame (in place) before it is saved: the screenshot blur areas. */
    private val processor: (Mat) -> Unit = {},
) {
    private val tag = "Diagnosis"
    /** Capture/OCR are serialized: OCR is CPU heavy and the user may tap twice. */
    private val lock = Any()

    fun handle(cmd: String, args: JsonObject): JsonElement = when (cmd) {
        "capture" -> synchronized(lock) {
            val f = frame() ?: throw IllegalStateException("no frame")
            val file = try {
                processor(f)
                Screenshots.save(screenshotsFolder, "capture", f)
            } finally {
                f.release()
            }
            Log.i(tag, "screenshot saved: ${file.path}")
            buildJsonObject { put("file", relative(file)) }
        }
        "ocr" -> synchronized(lock) { ocrJson() }
        "shots" -> {
            val shots = Screenshots.list(screenshotsFolder, (args.int("limit") ?: Screenshots.MAX_SHOTS).coerceIn(1, 1000))
            buildJsonObject {
                put("dir", screenshotsFolder.path)
                put("shots", JsonArray(shots.map { s ->
                    buildJsonObject {
                        put("stem", s.stem); put("title", s.title); put("folder", s.folder); put("time", s.time)
                        put("files", buildJsonObject { for ((k, v) in s.files) put(k, v) })
                    }
                }))
            }
        }
        "image" -> imageJson(args)
        "dumpThreads" -> {
            val text = threadDump()
            logsFolder.mkdirs()
            val file = File(logsFolder, "thread_dumps.txt")
            file.writeText(text)
            Log.i(tag, "Dumping threads to ${file.path}")
            buildJsonObject { put("path", file.path); put("text", text) }
        }
        else -> throw IllegalArgumentException("unknown command diagnosis.$cmd")
    }

    /** Full-frame OCR; saves the frame with the text boxes (ok-script `task.ocr(log=True, screenshot=True)`). */
    private fun ocrJson(): JsonElement {
        val recognizer = ocr() ?: throw IllegalStateException("OCR unavailable")
        val f = frame() ?: throw IllegalStateException("no frame")
        try {
            val t0 = System.nanoTime()
            val boxes = recognizer.ocr(f)
                .filter { it.width > 0 && it.height > 0 && it.confidence >= OCR_THRESHOLD && it.text.isNotBlank() }
                .map { Box(it.x, it.y, it.width, it.height, it.confidence, it.text) }
                .sortedWith(compareBy<Box> { it.y }.thenBy { it.x })
            val ms = (System.nanoTime() - t0) / 1_000_000
            // OCR reads the game as shown; the saved image is blurred like every screenshot
            processor(f)
            val file = Screenshots.save(screenshotsFolder, "ocr", f, boxes)
            Log.i(tag, "ocr found ${boxes.size} texts in $ms ms: ${boxes.joinToString(", ") { it.name.orEmpty() }}")
            return buildJsonObject {
                put("file", relative(file))
                put("ms", ms)
                put("texts", JsonArray(boxes.map { JsonPrimitive(it.name.orEmpty()) }))
                put("boxes", JsonArray(boxes.map {
                    buildJsonObject {
                        put("text", it.name.orEmpty()); put("confidence", it.confidence)
                        put("x", it.x); put("y", it.y); put("width", it.width); put("height", it.height)
                    }
                }))
            }
        } finally {
            f.release()
        }
    }

    private fun imageJson(args: JsonObject): JsonElement {
        val file = Screenshots.resolve(screenshotsFolder, args.str("file"))
        if (!file.isFile) throw IllegalArgumentException("Screenshot not found")
        val maxWidth = args.int("maxWidth") ?: 0
        if (maxWidth <= 0) {
            val bytes = file.readBytes()
            val (w, h) = pngSize(bytes) ?: throw IllegalArgumentException("Could not read image ${file.name}")
            return buildJsonObject {
                put("png", Base64.getEncoder().encodeToString(bytes))
                put("width", w); put("height", h); put("imageWidth", w); put("imageHeight", h)
            }
        }
        val m = ImageUtil.read(file.path)
        if (m.empty()) throw IllegalArgumentException("Could not read image ${file.name}")
        try {
            val scaled = if (m.cols() > maxWidth)
                ImageUtil.resize(m, maxWidth, maxOf(1, (m.rows() * maxWidth.toDouble() / m.cols()).toInt()), Imgproc.INTER_AREA)
            else m
            try {
                return buildJsonObject {
                    put("jpeg", Base64.getEncoder().encodeToString(ImageUtil.encodeJpeg(scaled, (args.int("quality") ?: 80).coerceIn(10, 100))))
                    put("width", scaled.cols()); put("height", scaled.rows())
                    put("imageWidth", m.cols()); put("imageHeight", m.rows())
                }
            } finally {
                if (scaled !== m) scaled.release()
            }
        } finally {
            m.release()
        }
    }

    private fun relative(file: File): String = file.relativeTo(screenshotsFolder).invariantSeparatorsPath

    private fun JsonObject.str(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull
    private fun JsonObject.int(k: String) = (this[k] as? JsonPrimitive)?.intOrNull

    companion object {
        /** ok-script's OCR default threshold. */
        const val OCR_THRESHOLD = 0.2

        /** Width/height from a PNG's IHDR chunk, or null when [bytes] is not a PNG. */
        fun pngSize(bytes: ByteArray): Pair<Int, Int>? {
            if (bytes.size < 24 || bytes[0] != 0x89.toByte() || bytes[1] != 'P'.code.toByte() ||
                bytes[2] != 'N'.code.toByte() || bytes[3] != 'G'.code.toByte()) return null
            fun int(o: Int) = ((bytes[o].toInt() and 0xff) shl 24) or ((bytes[o + 1].toInt() and 0xff) shl 16) or
                ((bytes[o + 2].toInt() and 0xff) shl 8) or (bytes[o + 3].toInt() and 0xff)
            return int(16) to int(20)
        }

        /** Every JVM thread's stack (ok-script `dump_threads`, plus the Java thread state). */
        @Suppress("DEPRECATION") // Thread.threadId() does not exist on Android
        fun threadDump(now: Date = Date()): String {
            val sb = StringBuilder()
            val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).format(now)
            val traces = Thread.getAllStackTraces().entries.sortedBy { it.key.id }
            sb.append("Thread dump at ").append(stamp).append(" (pid ").append(ProcessHandleCompat.pid())
                .append(", ").append(traces.size).append(" threads)\n\n")
            for ((t, stack) in traces) {
                sb.append("Stack for thread ").append(t.id).append(" (Name: ").append(t.name)
                    .append(", State: ").append(t.state)
                if (t.isDaemon) sb.append(", daemon")
                sb.append(", priority ").append(t.priority).append("):\n")
                if (stack.isEmpty()) sb.append("\t(no Java frames)\n")
                for (e in stack) sb.append("\tat ").append(e).append('\n')
                sb.append('\n')
            }
            return sb.toString().trimEnd() + "\n"
        }
    }
}

/** `ProcessHandle` is missing on older Android runtimes; fall back to /proc/self. */
private object ProcessHandleCompat {
    fun pid(): String = try {
        File("/proc/self").canonicalFile.name.takeIf { n -> n.all { it.isDigit() } }
            ?: ProcessHandle.current().pid().toString()
    } catch (_: Throwable) {
        "?"
    }
}
