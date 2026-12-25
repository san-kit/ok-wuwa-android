package com.okww.engine.task

import com.okww.engine.core.FeatureSet
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.Scalar
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * The executor catches errors per task. Something thrown outside that (here: the notifier failing inside the error
 * handler) used to end the executor thread for good: the engine kept answering the app, but nothing ran again.
 */
class ExecutorKeepsRunningTest {
    init {
        nu.pattern.OpenCV.loadLocally()
    }

    class First : BaseTask() {
        @Volatile var runs = 0
        override fun run(): Any? {
            runs++; return true
        }
    }

    class Second : BaseTask() {
        @Volatile var runs = 0
        override fun run(): Any? {
            runs++; return true
        }
    }

    private class NoInteraction : Interaction {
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

    private val dir = Files.createTempDirectory("okww-exec").toFile()
    private var executor: TaskExecutor? = null

    @AfterTest
    fun cleanup() {
        executor?.stop()
        dir.deleteRecursively()
    }

    private fun waitFor(timeoutMs: Long, cond: () -> Boolean): Boolean {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            if (cond()) return true
            Thread.sleep(50)
        }
        return cond()
    }

    @Test
    fun anErrorOutsideATaskDoesNotEndTheExecutor() {
        val frame = Mat(1080, 2376, CvType.CV_8UC3, Scalar(0.0, 0.0, 0.0))
        val capture = object : CaptureSource {
            override fun nextFrame(afterNanos: Long, timeoutMs: Long): Mat = frame.clone()
        }
        val host = object : EngineHost {
            override fun notify(title: String, message: String, error: Boolean, tray: Boolean, images: List<Mat>) {
                throw IllegalStateException("notifier broken")
            }
        }
        val ex = TaskExecutor(capture, NoInteraction(), FeatureSet(emptyList()), { null }, { null }, GlobalConfig(File(dir, "configs")),
            File(dir, "configs"), null, host)
        executor = ex
        val first = First()
        val second = Second()
        ex.registerTasks(listOf(first, second), emptyList())
        ex.start()

        first.enable()
        assertTrue(waitFor(10_000) { first.runs == 1 && ex.currentTask == null }, "first task ran")
        second.enable()
        assertTrue(waitFor(10_000) { second.runs == 1 }, "the executor still runs tasks after the error")
    }
}
