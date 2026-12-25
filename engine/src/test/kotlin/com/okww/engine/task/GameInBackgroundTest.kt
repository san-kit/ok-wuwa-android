package com.okww.engine.task

import com.okww.engine.core.FeatureSet
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.Scalar
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A task that is paused while the game is in the background (the floating panel's pause, then the app or home screen
 * in front; or Pause in the app during a task) waits for both. 4.0.1 went sleep -> waitGameInFront -> checkEnabled ->
 * sleep -> ... at once, until the task thread ran out of stack: a StackOverflowError for the task, or the whole engine
 * killed by SIGSEGV when the overflow hit native code ("Lost the connection to the engine").
 */
class GameInBackgroundTest {
    init {
        nu.pattern.OpenCV.loadLocally()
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

    /** Sleeps [seconds] once (like a task between two steps) and records how it ended. */
    private class SleepingTask(private val seconds: Double) : BaseTask() {
        val sleeping = CountDownLatch(1)
        @Volatile var finished = false
        @Volatile var error: Throwable? = null

        override fun run(): Any? {
            sleeping.countDown()
            try {
                sleep(seconds)
            } catch (e: TaskDisabledException) {
                throw e
            } catch (t: Throwable) {
                error = t
                throw t
            }
            finished = true
            return true
        }
    }

    private val dir = Files.createTempDirectory("okww-bg").toFile()
    private var executor: TaskExecutor? = null
    private val inFront = AtomicBoolean(true)
    private val deepestStack = AtomicInteger(0)

    @AfterTest
    fun cleanup() {
        executor?.stop()
        dir.deleteRecursively()
    }

    private fun waitFor(timeoutMs: Long, cond: () -> Boolean): Boolean {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            if (cond()) return true
            Thread.sleep(20)
        }
        return cond()
    }

    private fun start(task: BaseTask): TaskExecutor {
        val frame = Mat(1080, 2376, CvType.CV_8UC3, Scalar(0.0, 0.0, 0.0))
        val capture = object : CaptureSource {
            override fun nextFrame(afterNanos: Long, timeoutMs: Long): Mat = frame.clone()
        }
        val host = object : EngineHost {
            override fun notify(title: String, message: String, error: Boolean, tray: Boolean, images: List<Mat>) {}
            override fun isGameInFront(): Boolean {
                deepestStack.accumulateAndGet(Thread.currentThread().stackTrace.size, ::maxOf)
                return inFront.get()
            }
        }
        val ex = TaskExecutor(capture, NoInteraction(), FeatureSet(emptyList()), { null }, { null }, GlobalConfig(File(dir, "configs")),
            File(dir, "configs"), null, host)
        executor = ex
        ex.registerTasks(listOf(task), emptyList())
        ex.start()
        task.enable()
        return ex
    }

    @Test
    fun pausedWithTheGameInTheBackgroundWaitsForBoth() {
        val task = SleepingTask(0.5)
        val ex = start(task)
        assertTrue(task.sleeping.await(10, TimeUnit.SECONDS), "task started")

        inFront.set(false)
        ex.pause()
        Thread.sleep(3_000)
        assertNull(task.error, "no error while paused in the background")
        assertTrue(ex.currentTask === task && task.enabled, "the task is still running")
        assertTrue(deepestStack.get() < 150, "the wait does not nest (deepest stack ${deepestStack.get()} frames)")

        // back in the game but still paused: the task keeps waiting
        inFront.set(true)
        Thread.sleep(1_000)
        assertFalse(task.finished, "still paused: the sleep has not gone on")

        // the rest of the sleep after the resume (~0.5 s), not the 3 s in the background again
        ex.start()
        assertTrue(waitFor(2_000) { task.finished }, "the task went on soon after the resume")
        assertNull(task.error)
    }

    @Test
    fun theGameLeavingAndComingBackWhilePausedDoesNotNest() {
        val task = SleepingTask(0.3)
        val ex = start(task)
        assertTrue(task.sleeping.await(10, TimeUnit.SECONDS), "task started")
        ex.pause()
        repeat(4) {
            inFront.set(false); Thread.sleep(600)
            inFront.set(true); Thread.sleep(400)
        }
        assertNull(task.error)
        assertTrue(deepestStack.get() < 150, "no nesting across switches (deepest stack ${deepestStack.get()} frames)")
        ex.start()
        assertTrue(waitFor(2_000) { task.finished }, "the task went on soon after the resume")
    }

    @Test
    fun stopStillWorksWhileWaitingForTheGame() {
        val task = SleepingTask(30.0)
        val ex = start(task)
        assertTrue(task.sleeping.await(10, TimeUnit.SECONDS), "task started")
        inFront.set(false)
        ex.pause()
        Thread.sleep(600)
        ex.stopCurrentTask()
        assertTrue(waitFor(5_000) { ex.currentTask == null }, "the stop ended the task")
        assertNull(task.error, "stopped, not failed")
        assertFalse(task.finished)
        assertEquals(false, task.enabled)
    }
}
