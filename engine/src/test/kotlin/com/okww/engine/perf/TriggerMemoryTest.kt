package com.okww.engine.perf

import ai.onnxruntime.OrtEnvironment
import com.okww.engine.app.EngineCore
import com.okww.engine.app.Platform
import com.okww.engine.core.DirTemplateSource
import com.okww.engine.ocr.PaddleOcr
import com.okww.engine.task.CaptureSource
import com.okww.engine.task.TouchDevice
import com.okww.engine.task.TextRecognizer
import com.okww.engine.task.OcrResultLine
import org.opencv.core.Mat
import org.opencv.imgcodecs.Imgcodecs
import java.io.File
import java.nio.file.Files
import kotlin.test.Test

/**
 * Manual profiling (skipped unless -Dokww.memtest=<frame.png>): runs each trigger task alone on a fixed frame for a
 * few seconds and prints the process RSS growth, to find native (OpenCV) garbage hot spots.
 * ./gradlew :engine:test --tests '*TriggerMemoryTest*' -Dokww.memtest=/path/frame.png
 */
class TriggerMemoryTest {
    @Test
    fun triggerGarbage() {
        val framePath = System.getProperty("okww.memtest") ?: return
        nu.pattern.OpenCV.loadLocally()
        val frame = Imgcodecs.imread(framePath, Imgcodecs.IMREAD_COLOR)
        check(!frame.empty()) { "cannot read $framePath" }
        val dir = Files.createTempDirectory("okww-mem").toFile()
        val capture = object : CaptureSource {
            override fun nextFrame(afterNanos: Long, timeoutMs: Long): Mat? {
                Thread.sleep(16)
                return frame.clone()
            }
        }
        val touch = object : TouchDevice {
            override val displayWidth = 3168
            override val displayHeight = 1440
            override val displayRotation = 3
            override fun down(id: Int, x: Float, y: Float) = true
            override fun move(id: Int, x: Float, y: Float) = true
            override fun up(id: Int) = true
            override fun cancelAll() {}
            override fun key(keyCode: Int, down: Boolean) = true
        }
        val platform = object : Platform {
            override val versionName = "test"
            override val versionCode = 0
            override val apkPath = ""
            override val apkMtime = 0L
            override val pid = ProcessHandle.current().pid()
            override fun isAppInFront(pkg: String) = true
            override fun launchApp(pkg: String) = true
            override fun appPid(pkg: String): Long? = 1L
        }
        val env = OrtEnvironment.getEnvironment()
        val ocrDir = File("app/src/main/assets/models/ocr")
        val ocr = PaddleOcr(env, File(ocrDir, "det.onnx").readBytes(), File(ocrDir, "rec.onnx").readBytes(), File(ocrDir, "dict.txt").readLines())
        val recognizer = object : TextRecognizer {
            override fun ocr(image: Mat): List<OcrResultLine> =
                ocr.ocr(image).map { OcrResultLine(it.text, it.confidence.toDouble(), it.x, it.y, it.width, it.height) }
            override fun recognize(crops: List<Mat>): List<Pair<String, Double>> =
                ocr.recognize(crops).map { it.text to it.confidence.toDouble() }
        }
        val core = EngineCore(
            platform, capture, touch, listOf(DirTemplateSource(File("app/src/main/assets/templates"))), dir,
            { recognizer }, { null },
        )
        val ex = core.executor
        val noop = object : com.okww.engine.ww.task.BaseWWTask() {
            override val isTrigger: Boolean get() = true
            override val name = "NoopTrigger"
            override fun run(): Any? = null
        }
        noop.attach(ex); noop.postInit()
        ex.triggerTasks.add(noop)
        val frameOnly = object : com.okww.engine.ww.task.BaseWWTask() {
            override val isTrigger: Boolean get() = true
            override val name = "FrameOnlyTrigger"
            override fun run(): Any? { nextFrame(); return null }
        }
        frameOnly.attach(ex); frameOnly.postInit()
        ex.triggerTasks.add(frameOnly)
        val triggers = ex.triggerTasks.toList()
        fun heapMb(): Long = Runtime.getRuntime().totalMemory() / (1024 * 1024)
        fun rssMb(): Long {
            val p = ProcessBuilder("ps", "-o", "rss=", "-p", ProcessHandle.current().pid().toString()).start()
            return p.inputStream.bufferedReader().readText().trim().toLong() / 1024
        }
        if (System.getProperty("okww.memtest.ops") != null) {
            ex.pause()
            for (x in triggers) x.disable()
            val pex = core.probeExecutor
            val ft = com.okww.engine.ww.task.FastTravelTask().also { it.attachForProbe(pex) }
            val ops = linkedMapOf<String, () -> Unit>(
                "nextFrame" to { pex.nextFrame() },
                "findOne gray_teleport (same frame)" to { ft.findOne("gray_teleport") },
                "nextFrame+findOne" to { pex.nextFrame(); ft.findOne("gray_teleport") },
                "inTeamAndWorld" to { pex.nextFrame(); ft.inTeamAndWorld() },
                "FastTravel.run" to { pex.nextFrame(); ft.run() },
            )
            pex.nextFrame()
            for ((label, op) in ops) {
                System.gc(); System.runFinalization(); System.gc(); Thread.sleep(300)
                val before = rssMb()
                val t0 = System.currentTimeMillis()
                repeat(200) { op() }
                val after = rssMb()
                println("MEMTEST op $label x200: rss $before -> $after MB (+${after - before}) heap ${heapMb()} MB in ${System.currentTimeMillis() - t0} ms")
            }
            core.shutdown()
            dir.deleteRecursively()
            return
        }
        val only = System.getProperty("okww.memtest.only")
        for (t in triggers.filter { only == null || it.name == only || it.javaClass.simpleName == only } + listOf(null)) {
            ex.pause()
            for (x in triggers) x.disable()
            Thread.sleep(500)
            System.gc(); System.runFinalization(); System.gc()
            Thread.sleep(500)
            val before = rssMb()
            if (t != null) {
                t.enable(); ex.start()
            }
            val runs0 = t?.lastTriggerTime ?: 0
            val secs = (System.getProperty("okww.memtest.secs") ?: "8").toInt()
            for (i in 0 until secs / 5) {
                Thread.sleep(5000); println("MEMTEST   ${t?.name} t=${(i + 1) * 5}s rss ${rssMb()} MB heap ${heapMb()} MB")
            }
            Thread.sleep((secs % 5) * 1000L)
            val after = rssMb()
            ex.pause()
            println("MEMTEST ${t?.name ?: "none"}: rss $before -> $after MB (+${after - before}) lastTrigger=${t?.lastTriggerTime ?: 0} (was $runs0)")
        }
        core.shutdown()
        dir.deleteRecursively()
    }
}
