package com.okww.engine.app

import com.okww.engine.core.Box
import com.okww.engine.core.ImageUtil
import com.okww.engine.core.Screenshots
import com.okww.engine.task.OcrResultLine
import com.okww.engine.task.TextRecognizer
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import java.io.File
import java.nio.file.Files
import java.util.Base64
import java.util.Calendar
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DiagnosisCommandsTest {
    private lateinit var dir: File
    private val shots get() = File(dir, "screenshots")
    private val logs get() = File(dir, "logs")
    private var frameSource: () -> Mat? = { frame() }
    private var recognizer: TextRecognizer? = null
    private lateinit var cmds: DiagnosisCommands

    @BeforeTest
    fun setUp() {
        nu.pattern.OpenCV.loadLocally()
        dir = Files.createTempDirectory("okww-diagnosis").toFile()
        cmds = DiagnosisCommands(shots, logs, { frameSource() }, { recognizer })
    }

    @AfterTest
    fun tearDown() {
        dir.deleteRecursively()
    }

    private fun frame(w: Int = 320, h: Int = 180): Mat {
        val m = Mat(h, w, CvType.CV_8UC3)
        Core.randu(m, 0.0, 255.0)
        return m
    }

    private fun date(ms: Int) = Calendar.getInstance().apply {
        clear(); set(2024, Calendar.MAY, 1, 12, 30, 45); set(Calendar.MILLISECOND, ms)
    }.time

    private fun args(vararg kv: Pair<String, Any>) = buildJsonObject {
        for ((k, v) in kv) when (v) {
            is Int -> put(k, v)
            else -> put(k, v.toString())
        }
    }

    @Test
    fun namingFollowsOkScript() {
        assertEquals("2024-05-01_12-30-45-007_count_down_12.00%", Screenshots.fileStem("count_down 12.00%", date(7)))
        assertEquals("2024-05-01_12-30-45-007_screenshot", Screenshots.fileStem(null, date(7)))
        assertEquals("2024-05-01_12-30-45-007_ab", Screenshots.fileStem("a:b?", date(7)))
        assertEquals("log" to "log_error", Screenshots.splitName("log/log_error"))
        assertEquals("a/b" to "x", Screenshots.splitName("../a/./b\\x"))
        assertEquals("" to "x", Screenshots.splitName("x"))
        assertEquals("error_DailyTask", Screenshots.title("2024-05-01_12-30-45-123_error_DailyTask"))
        assertEquals("ocr", Screenshots.title("2024-05-01_12-30-45_ocr"))
        assertEquals("2024-05-01_12-30-45-123_", Screenshots.title("2024-05-01_12-30-45-123_")) // never empty
        assertEquals("#2 Start_95", Screenshots.boxLabel(1, Box(0, 0, 1, 1, 0.951, "Start")))
        assertEquals("#1_80", Screenshots.boxLabel(0, Box(0, 0, 1, 1, 0.8, "开始")))
    }

    @Test
    fun saveWritesPairsWithUniqueStems() {
        val f = frame()
        val now = date(123)
        val a = Screenshots.save(shots, "log/log error", f, null, now)
        assertEquals(File(shots, "log/2024-05-01_12-30-45-123_log_error_original.png"), a)
        assertTrue(a.isFile)
        val b = Screenshots.save(shots, "log/log error", f, listOf(Box(10, 10, 50, 20, 0.9, "Hi")), now)
        assertEquals("2024-05-01_12-30-45-123_log_error_2_original.png", b.name)
        assertTrue(File(b.parentFile, "2024-05-01_12-30-45-123_log_error_2_boxed.png").isFile)
        // boxes are drawn on a copy only
        val orig = ImageUtil.read(b.path)
        val diff = Mat(); Core.absdiff(orig, f, diff)
        assertEquals(0.0, Core.sumElems(diff).`val`.sum())
        val boxed = ImageUtil.read(File(b.parentFile, "2024-05-01_12-30-45-123_log_error_2_boxed.png").path)
        Core.absdiff(boxed, f, diff)
        assertTrue(Core.sumElems(diff).`val`.sum() > 0)
        f.release()
    }

    @Test
    fun listPairsAndSortsNewestFirst() {
        shots.mkdirs()
        fun touch(rel: String, mtime: Long) = File(shots, rel).apply { parentFile.mkdirs(); writeBytes(byteArrayOf(1)); setLastModified(mtime) }
        touch("2024-05-01_10-00-00-000_old_original.png", 1_000_000)
        touch("2024-05-01_11-00-00-000_ocr_original.png", 2_000_000)
        touch("2024-05-01_11-00-00-000_ocr_boxed.png", 2_001_000)
        touch("script/2024-05-01_12-00-00-000_my_original.png", 3_000_000)
        touch("legacy_name.png", 500_000)
        touch("notes.txt", 9_000_000)
        val list = Screenshots.list(shots)
        assertEquals(listOf("script/2024-05-01_12-00-00-000_my", "2024-05-01_11-00-00-000_ocr", "2024-05-01_10-00-00-000_old", "legacy_name"),
            list.map { it.stem })
        val ocr = list[1]
        assertEquals("ocr", ocr.title)
        assertEquals(2_001_000, ocr.time)
        assertEquals(mapOf("original" to "2024-05-01_11-00-00-000_ocr_original.png", "boxed" to "2024-05-01_11-00-00-000_ocr_boxed.png"), ocr.files)
        assertEquals("2024-05-01_11-00-00-000_ocr_boxed.png", ocr.path())
        assertEquals("script", list[0].folder)
        assertEquals("my", list[0].title)
        assertEquals("legacy_name.png", list[3].files["original"])
        assertEquals(2, Screenshots.list(shots, 2).size)
        assertTrue(Screenshots.list(File(dir, "missing")).isEmpty())

        // IPC form
        val json = cmds.handle("shots", args("limit" to 3)).jsonObject["shots"]!!.jsonArray
        assertEquals(3, json.size)
        val first = json[0].jsonObject
        assertEquals("my", first["title"]!!.jsonPrimitive.content)
        assertEquals("script", first["folder"]!!.jsonPrimitive.content)
        assertEquals(3_000_000, first["time"]!!.jsonPrimitive.long)
        assertEquals("script/2024-05-01_12-00-00-000_my_original.png", first["files"]!!.jsonObject["original"]!!.jsonPrimitive.content)
        assertNull(first["files"]!!.jsonObject["boxed"])
    }

    @Test
    fun pathValidation() {
        shots.mkdirs()
        File(dir, "secret.png").writeBytes(byteArrayOf(1))
        for (bad in listOf("../secret.png", "/etc/passwd.png", "a/../../secret.png", "", "x.txt", "..\\secret.png")) {
            assertFailsWith<IllegalArgumentException>(bad) { Screenshots.resolve(shots, bad) }
            assertFailsWith<IllegalArgumentException>(bad) { cmds.handle("image", args("file" to bad)) }
        }
        assertEquals(File(shots, "log/a.png").canonicalFile, Screenshots.resolve(shots, "log/a.png"))
        assertFailsWith<IllegalArgumentException> { cmds.handle("image", args("file" to "missing.png")) }
    }

    @Test
    fun savedFramesGoThroughTheProcessor() {
        // EngineCore passes the screenshot blur (game UID); here: paint the top-left corner white
        val painted = DiagnosisCommands(shots, logs, { frame() }, { null }) { m ->
            m.submat(0, 10, 0, 10).setTo(org.opencv.core.Scalar(255.0, 255.0, 255.0))
        }
        val file = painted.handle("capture", JsonObject(emptyMap())).jsonObject["file"]!!.jsonPrimitive.content
        val saved = org.opencv.imgcodecs.Imgcodecs.imread(File(shots, file).path)
        val corner = saved.submat(0, 10, 0, 10)
        assertEquals(255.0, Core.mean(corner).`val`.take(3).average(), "processed area")
        assertTrue(Core.mean(saved).`val`.take(3).average() < 200.0, "the rest is the random frame")
        corner.release(); saved.release()
    }

    @Test
    fun captureAndImage() {
        val file = cmds.handle("capture", JsonObject(emptyMap())).jsonObject["file"]!!.jsonPrimitive.content
        assertTrue(Regex("\\d{4}-\\d{2}-\\d{2}_\\d{2}-\\d{2}-\\d{2}-\\d{3}_capture_original\\.png").matches(file), file)
        assertTrue(File(shots, file).isFile)

        val png = cmds.handle("image", args("file" to file)).jsonObject
        assertEquals(320, png["width"]!!.jsonPrimitive.int)
        assertEquals(180, png["height"]!!.jsonPrimitive.int)
        val decoded = ImageUtil.decode(Base64.getDecoder().decode(png["png"]!!.jsonPrimitive.content))
        assertEquals(320, decoded.cols())

        val jpeg = cmds.handle("image", args("file" to file, "maxWidth" to 160, "quality" to 60)).jsonObject
        assertEquals(160, jpeg["width"]!!.jsonPrimitive.int)
        assertEquals(90, jpeg["height"]!!.jsonPrimitive.int)
        assertEquals(320, jpeg["imageWidth"]!!.jsonPrimitive.int)
        assertNotNull(jpeg["jpeg"])

        frameSource = { null }
        assertEquals("no frame", assertFailsWith<IllegalStateException> { cmds.handle("capture", JsonObject(emptyMap())) }.message)
    }

    @Test
    fun ocrSavesOriginalAndBoxed() {
        assertEquals("OCR unavailable", assertFailsWith<IllegalStateException> { cmds.handle("ocr", JsonObject(emptyMap())) }.message)
        val f = frame()
        frameSource = { f.clone() }
        recognizer = object : TextRecognizer {
            override fun ocr(image: Mat) = listOf(
                OcrResultLine("Bottom", 0.9, 10, 120, 60, 20),
                OcrResultLine("Top", 0.95, 30, 10, 60, 20),
                OcrResultLine("noise", 0.1, 0, 0, 5, 5),
                OcrResultLine("empty", 0.9, 0, 0, 0, 5),
            )
            override fun recognize(crops: List<Mat>) = emptyList<Pair<String, Double>>()
        }
        val r = cmds.handle("ocr", JsonObject(emptyMap())).jsonObject
        assertEquals(listOf("Top", "Bottom"), r["texts"]!!.jsonArray.map { it.jsonPrimitive.content })
        val file = r["file"]!!.jsonPrimitive.content
        assertTrue(file.endsWith("_ocr_original.png"), file)
        assertTrue(File(shots, file.replace("_original.png", "_boxed.png")).isFile)
        val shot = Screenshots.list(shots).single()
        assertEquals(setOf("original", "boxed"), shot.files.keys)
        assertEquals("ocr", shot.title)

        // no text: only the original is written
        recognizer = object : TextRecognizer {
            override fun ocr(image: Mat) = emptyList<OcrResultLine>()
            override fun recognize(crops: List<Mat>) = emptyList<Pair<String, Double>>()
        }
        val empty = cmds.handle("ocr", JsonObject(emptyMap())).jsonObject
        assertTrue(empty["texts"]!!.jsonArray.isEmpty())
        assertEquals(2, Screenshots.list(shots).size)
        f.release()
    }

    @Test
    fun dumpThreads() {
        val t = Thread({ Thread.sleep(10_000) }, "diagnosis-test-sleeper").apply { isDaemon = true; start() }
        try {
            val r = cmds.handle("dumpThreads", JsonObject(emptyMap())).jsonObject
            val path = r["path"]!!.jsonPrimitive.content
            assertEquals(File(logs, "thread_dumps.txt").path, path)
            val text = File(path).readText()
            assertEquals(text, r["text"]!!.jsonPrimitive.content)
            assertTrue(text.contains("(Name: diagnosis-test-sleeper, State: TIMED_WAITING, daemon"), text)
            assertTrue(text.contains("java.lang.Thread.sleep("), text)
            assertTrue(text.contains("Name: ${Thread.currentThread().name}"))
        } finally {
            t.interrupt()
        }
    }

    @Test
    fun pngSize() {
        val f = frame(33, 17)
        assertEquals(33 to 17, DiagnosisCommands.pngSize(ImageUtil.encodePng(f)))
        assertNull(DiagnosisCommands.pngSize(ImageUtil.encodeJpeg(f)))
        f.release()
    }

    @Test
    fun unknownCommand() {
        assertFailsWith<IllegalArgumentException> { cmds.handle("nope", JsonObject(emptyMap())) }
    }
}
