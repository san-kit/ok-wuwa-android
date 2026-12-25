package com.okww.engine.task

import com.okww.engine.core.FeatureSet
import com.okww.engine.core.Box
import com.okww.engine.core.Log
import com.okww.engine.core.Screenshots
import com.okww.engine.core.truthy
import org.opencv.core.Mat
import java.io.File
import java.util.Date
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.max
import kotlin.math.min

/** Per-frame memo, cleared on every reset_scene (port of ok-script BaseScene / WWScene caching). */
open class Scene {
    private val memo = HashMap<String, Any?>()
    open fun reset() {
        memo.clear()
    }

    @Suppress("UNCHECKED_CAST")
    fun <T> cached(key: String, f: () -> T): T {
        if (memo.containsKey(key)) return memo[key] as T
        val v = f()
        memo[key] = v
        return v
    }
}

/**
 * Single-threaded task executor. Port of ok-script TaskExecutor semantics:
 * one-time queue first, then enabled one-time tasks, then trigger tasks round-robin;
 * cooperative cancellation through [checkEnabled] at every sleep / frame / input.
 */
class TaskExecutor(
    val capture: CaptureSource,
    val interaction: Interaction,
    val featureSet: FeatureSet,
    private val ocrProvider: () -> TextRecognizer?,
    private val detectorProvider: () -> ObjectDetector?,
    val globalConfig: GlobalConfig,
    val configFolder: File?,
    val screenshotsFolder: File?,
    val host: EngineHost,
    val waitSceneTimeout: Double = 10.0,
    val waitUntilSettleTime: Double = 0.0,
) {
    private val tag = "TaskExecutor"
    /** Copy-on-write: custom script tasks are added/removed at runtime while other threads iterate. */
    val onetimeTasks = java.util.concurrent.CopyOnWriteArrayList<BaseTask>()
    val triggerTasks = ArrayList<BaseTask>()
    private val onetimeQueue = ArrayDeque<BaseTask>()
    @Volatile
    var currentTask: BaseTask? = null
        private set
    @Volatile
    var paused = true
        private set
    private val exit = AtomicBoolean(false)
    private val wakeLock = Object()
    private var wakeVersion = 0L
    private var thread: Thread? = null
    var scene: Scene = Scene()

    @Volatile
    var debugMode = false

    // frame cache
    private var frameMat: Mat? = null
    private var lastFrameMat: Mat? = null
    private var lastFrameTime = 0L
    var frameWidth = 0; private set
    var frameHeight = 0; private set

    private var triggerTaskIndex = -1
    private var pauseStart = 0L
    @Volatile
    private var pauseEndTime = 0L

    /** Trigger Interval (ms) between trigger passes. */
    @Volatile
    var triggerIntervalMs = 1L

    val ocr: TextRecognizer? by lazy { ocrProvider() }
    val detector: ObjectDetector? by lazy { detectorProvider() }
    val textFix = HashMap<String, String>()

    private val screenshotWorker = Executors.newSingleThreadExecutor { r -> Thread(r, "screenshot").apply { isDaemon = true } }

    fun registerTasks(onetime: List<BaseTask>, trigger: List<BaseTask>) {
        onetimeTasks.clear(); onetimeTasks.addAll(onetime)
        triggerTasks.clear(); triggerTasks.addAll(trigger)
        for (t in onetime + trigger) t.attach(this)
        for (t in onetime + trigger) t.postInit()
    }

    /** Registers a one-time task at runtime (custom scripts). */
    fun addOnetimeTask(task: BaseTask) {
        task.attach(this)
        task.postInit()
        onetimeTasks.add(task)
        host.onTaskStateChanged()
    }

    /** Unregisters a one-time task; refused (false) while it is running. */
    fun removeOnetimeTask(task: BaseTask): Boolean {
        synchronized(wakeLock) {
            if (task.running || currentTask === task) return false
            onetimeQueue.remove(task)
            onetimeTasks.remove(task)
        }
        if (task.enabled) task.disable()
        try {
            task.onDestroy()
        } catch (_: Throwable) {
        }
        host.onTaskStateChanged()
        return true
    }

    fun allTasks(): List<BaseTask> = onetimeTasks + triggerTasks

    fun <T : BaseTask> getTaskByClass(cls: Class<T>): T? = allTasks().firstOrNull { cls.isInstance(it) }?.let { cls.cast(it) }

    fun getTaskByName(name: String): BaseTask? = allTasks().firstOrNull { it.name == name || it.displayName == name || it.javaClass.simpleName == name || it.taskId == name }

    // ---------------------------------------------------------------- lifecycle

    fun startThread() {
        if (thread != null) return
        thread = Thread({ execute() }, "TaskExecutor").apply { isDaemon = true; start() }
    }

    /** Unpause (ok-script executor.start()). */
    fun start() {
        startThread()
        synchronized(wakeLock) {
            if (paused) {
                paused = false
                if (pauseStart > 0) pauseEndTime += System.currentTimeMillis() - pauseStart
                pauseStart = 0
            }
            wake()
        }
        host.onTaskStateChanged()
    }

    fun pause() {
        synchronized(wakeLock) {
            paused = true
            pauseStart = System.currentTimeMillis()
            wake()
        }
        resetScene(false)
        host.onTaskStateChanged()
    }

    fun stop() {
        exit.set(true)
        synchronized(wakeLock) { wake() }
        try {
            interaction.releaseAll()
        } catch (_: Throwable) {
        }
    }

    val exiting get() = exit.get()

    private fun wake() {
        wakeVersion++
        wakeLock.notifyAll()
    }

    fun wakeUp() = synchronized(wakeLock) { wake() }

    fun enqueueOnetime(task: BaseTask) {
        synchronized(wakeLock) {
            if (task !in onetimeQueue) onetimeQueue.addLast(task)
            wake()
        }
    }

    fun removeOnetime(task: BaseTask) {
        synchronized(wakeLock) {
            onetimeQueue.remove(task)
            wake()
        }
    }

    /** Stop the running task (stop button). */
    fun stopCurrentTask() {
        currentTask?.let {
            it.disable()
            it.unpause()
        }
        try {
            interaction.releaseAll()
        } catch (_: Throwable) {
        }
    }

    private fun waitForActivity(seconds: Double, version: Long) {
        synchronized(wakeLock) {
            if (wakeVersion != version || exit.get()) return
            wakeLock.wait(max(1L, (seconds * 1000).toLong()))
        }
    }

    // ---------------------------------------------------------------- frames

    fun resetScene(checkEnabled: Boolean = true) {
        if (checkEnabled) checkEnabled()
        frameMat = null
        scene.reset()
    }

    val isOnExecutorThread get() = Thread.currentThread() === thread

    fun checkEnabled(checkPause: Boolean = true) {
        if (checkPause && blockedByPause()) sleep(1.0)
        val t = currentTask
        if (t != null && !t.enabled) {
            if (isOnExecutorThread) currentTask = null
            throw TaskDisabledException()
        }
    }

    private fun blockedByPause() = paused && !debugMode

    /**
     * Total ms the executor thread spent blocked by a pause or while the game was in the background. Waits discount
     * it, so pausing or leaving the game for a while does not make the step that was waiting time out on return.
     */
    @Volatile
    var blockedMs = 0L
        private set

    /** The game left the foreground (another app, home screen): never act on what is on screen then. */
    private fun inBackground() = !debugMode && !host.isGameInFront()

    /**
     * Blocks until the game is in the foreground again; lifts held touches first. Stop requests still work. A pause
     * is left to the caller (its own loop waits for it once the game is back): checking it here meant sleep(), which
     * comes straight back here while the game is away, and a paused task in the background nested until the thread
     * ran out of stack (4.0.1: a StackOverflowError, or the engine killed by SIGSEGV).
     */
    private fun waitGameInFront() {
        if (!inBackground()) return
        interaction.releaseAll()
        Log.i(tag, "game is not in the foreground, waiting")
        host.onTaskStateChanged()
        val t0 = System.currentTimeMillis()
        try {
            while (!exit.get() && inBackground()) {
                checkEnabled(checkPause = false)
                currentTask?.takeIf { !it.isTrigger }?.let { host.onGameInBackground(it) }
                synchronized(wakeLock) { wakeLock.wait(500) }
            }
        } finally {
            blockedMs += System.currentTimeMillis() - t0
            // paused meanwhile: sleep() moves its end past this wait already, so the resume adds only the time
            // paused from now on (adding all of it again left the task idle after a resume for as long as the
            // game had been away)
            synchronized(wakeLock) { if (paused && pauseStart > 0) pauseStart = System.currentTimeMillis() }
        }
        Log.i(tag, "game is in the foreground again")
        host.onTaskStateChanged()
        checkEnabled(checkPause = false)
        resetScene(false)
    }

    /** Capture a fresh frame (newer than now), waiting up to [timeOut] seconds. */
    fun nextFrame(timeOut: Double = 6.0): Mat? {
        resetScene()
        checkNativeMemory()
        waitGameInFront()
        val start = System.currentTimeMillis()
        while (!exit.get()) {
            checkEnabled()
            val elapsed = (System.currentTimeMillis() - start) / 1000.0
            if (timeOut > 0 && elapsed >= timeOut) return null
            val remainingMs = ((timeOut - elapsed) * 1000).toLong().coerceAtLeast(1)
            val requestNanos = System.nanoTime() - 2_000_000 // allow frames composed in the last 2 ms
            // Prefer a frame produced after the request; fall back to the latest if the screen is static.
            var f = capture.nextFrame(requestNanos, min(150L, remainingMs))
            if (f == null) f = capture.nextFrame(0, min(1000L, remainingMs))
            if (f != null && f.cols() > 10 && f.rows() > 10) {
                setFrame(f)
                blurProcessor?.let {
                    try {
                        it.nextFrame(f)
                    } catch (t: Throwable) {
                        Log.w(tag, "blur overlay: $t")
                    }
                }
                return f
            }
            sleep(min(0.2, remainingMs / 1000.0))
        }
        throw FinishedException()
    }

    /** ok-script blur_overlay_processor: fed with every captured frame. */
    @Volatile
    var blurProcessor: com.okww.engine.core.BlurOverlayProcessor? = null

    private var lastMemCheck = 0L
    private var memLimit = MEM_LIMIT_BYTES

    /**
     * OpenCV Mats free their native buffers only when the Java GC finalizes them, and the Java heap barely grows
     * (a Mat object is ~100 bytes for a multi-MB buffer), so without help native memory piles up between GCs.
     * Python frees numpy arrays by refcount. A busy loop of trigger passes reached 5.7 GB in a minute, after which
     * Android's low-memory killer closed every other app including the game (the engine itself is unkillable).
     * Here: every 250 ms, when the engine's RSS is over the limit, collect and finalize. The limit adapts if the
     * live set itself is larger.
     */
    fun checkNativeMemory() {
        val now = System.currentTimeMillis()
        if (now - lastMemCheck < 250) return
        lastMemCheck = now
        val rss = rssBytes() ?: return
        if (rss < memLimit) return
        val t0 = System.nanoTime()
        System.gc()
        System.runFinalization()
        val after = rssBytes() ?: rss
        memLimit = maxOf(MEM_LIMIT_BYTES, after + 256L * MB)
        Log.d(tag, "native memory ${rss / MB} MB -> ${after / MB} MB after gc (${(System.nanoTime() - t0) / 1_000_000} ms), limit ${memLimit / MB} MB")
    }

    /** Debug: attribute RSS growth to trigger task runs (debug.memprof); logged every 20 s. */
    @Volatile
    var memProfile = false
    private val memGrowth = HashMap<String, LongArray>()
    private var memProfileLogged = 0L

    private fun profileMemory(task: BaseTask, rss0: Long) {
        val d = (rssBytes() ?: return) - rss0
        val a = memGrowth.getOrPut(task.javaClass.simpleName) { LongArray(2) }
        a[0] += d; a[1]++
        val now = System.currentTimeMillis()
        if (now - memProfileLogged > 20_000) {
            memProfileLogged = now
            Log.i(tag, "memprof: " + memGrowth.entries.joinToString { (k, v) -> "$k ${v[0] / MB} MB/${v[1]} runs" })
            memGrowth.clear()
        }
    }

    private fun rssBytes(): Long? = try {
        java.io.File("/proc/self/statm").readText().trim().split(' ')[1].toLong() * 4096L
    } catch (_: Exception) {
        null
    }

    private fun setFrame(f: Mat) {
        lastFrameMat?.let { if (it !== f) it.release() }
        frameMat = f
        lastFrameMat = f
        lastFrameTime = System.currentTimeMillis()
        if (f.cols() != frameWidth || f.rows() != frameHeight) {
            frameWidth = f.cols(); frameHeight = f.rows()
            interaction.setFrameSize(frameWidth, frameHeight)
            featureSet.checkSize(frameWidth, frameHeight)
        }
    }

    /** Cached frame, capturing one if needed (6 s timeout); may be null. */
    val frame: Mat?
        get() {
            while (blockedByPause()) sleep(1.0)
            if (exit.get()) throw FinishedException()
            return frameMat ?: nextFrame()
        }

    fun nullableFrame(): Mat? = frameMat

    // ---------------------------------------------------------------- sleep / wait

    fun sleep(timeout: Double) {
        resetScene(false)
        checkNativeMemory()
        if (timeout <= 0) return
        if (debugMode) {
            Thread.sleep((timeout * 1000).toLong()); return
        }
        pauseEndTime = System.currentTimeMillis() + (timeout * 1000).toLong()
        while (true) {
            checkEnabled(false)
            var nextSleepCheckMs: Long? = null
            val task = currentTask
            if (task != null && task.sleepCheckInterval >= 0) {
                val elapsed = System.currentTimeMillis() / 1000.0 - task.lastSleepCheckTime
                if (!task.inSleepCheck && elapsed >= task.sleepCheckInterval) {
                    // ok-script: next_frame(); task.sleep_check(); reset_scene() (nested sleeps must not move our end time)
                    val savedEnd = pauseEndTime
                    task.inSleepCheck = true
                    try {
                        nextFrame()
                        task.sleepCheck()
                        resetScene()
                    } finally {
                        task.lastSleepCheckTime = System.currentTimeMillis() / 1000.0
                        task.inSleepCheck = false
                        pauseEndTime = savedEnd
                    }
                    nextSleepCheckMs = (task.sleepCheckInterval * 1000).toLong()
                } else if (!task.inSleepCheck) {
                    nextSleepCheckMs = (max(0.0, task.sleepCheckInterval - elapsed) * 1000).toLong()
                }
            }
            if (exit.get()) throw FinishedException()
            val taskPaused = currentTask?.paused == true
            if (inBackground()) {
                // the remaining sleep continues once the game is back (actions after it need the game)
                waitGameInFront()
                pauseEndTime = max(pauseEndTime, System.currentTimeMillis() + 500)
                continue
            }
            if (!(blockedByPause() || taskPaused)) {
                var toSleep = pauseEndTime - System.currentTimeMillis()
                if (toSleep <= 0) return
                if (nextSleepCheckMs != null) toSleep = min(toSleep, nextSleepCheckMs)
                synchronized(wakeLock) { wakeLock.wait(max(1L, min(toSleep, 1000L))) }
            } else {
                val t0 = System.currentTimeMillis()
                synchronized(wakeLock) { wakeLock.wait(100) }
                blockedMs += System.currentTimeMillis() - t0
            }
        }
    }

    fun <T> waitCondition(
        condition: () -> T?,
        timeOut: Double = 0.0,
        preAction: (() -> Unit)? = null,
        postAction: (() -> Unit)? = null,
        settleTime: Double = -1.0,
        raiseIfNotFound: Boolean = false,
        refreshFrame: Boolean = true,
    ): T? {
        resetScene()
        val start = System.currentTimeMillis()
        val blocked0 = blockedMs
        val timeout = if (timeOut == 0.0) waitSceneTimeout else timeOut
        var settle = settleTime
        var settled = 0L
        while (!exit.get()) {
            preAction?.invoke()
            if (refreshFrame) nextFrame() else resetScene()
            val result = condition()
            if (truthy(result)) {
                if (settle == -1.0) settle = waitUntilSettleTime
                if (settle > 0) {
                    val now = System.currentTimeMillis()
                    if (settled > 0 && (now - settled) / 1000.0 > settle) return result
                    if (settled == 0L) settled = now
                    continue
                } else return result
            } else settled = 0
            postAction?.invoke()
            if ((System.currentTimeMillis() - start - (blockedMs - blocked0)) / 1000.0 > timeout) break
            if (!refreshFrame) Thread.sleep(50)
        }
        if (raiseIfNotFound) throw WaitFailedException()
        return null
    }

    // ---------------------------------------------------------------- main loop

    private data class Next(val task: BaseTask?, val cycled: Boolean, val isTrigger: Boolean)

    private fun nextTask(): Next {
        synchronized(wakeLock) {
            while (onetimeQueue.isNotEmpty()) {
                val t = onetimeQueue.first()
                if (t.enabled) return Next(t, false, false)
                onetimeQueue.removeFirst()
            }
        }
        onetimeTasks.firstOrNull { it.enabled }?.let { return Next(it, false, false) }
        var cycled = false
        repeat(triggerTasks.size) {
            if (triggerTaskIndex >= triggerTasks.size - 1) {
                triggerTaskIndex = -1
                if (triggerIntervalMs > 0) Thread.sleep(triggerIntervalMs)
                cycled = true
            }
            triggerTaskIndex++
            val t = triggerTasks[triggerTaskIndex]
            if (t.enabled && t.shouldTrigger()) return Next(t, cycled, true)
        }
        return Next(null, cycled, false)
    }

    private fun nextTriggerDelay(): Double {
        var d = 1.0
        val now = System.currentTimeMillis()
        for (t in triggerTasks) if (t.enabled && t.triggerInterval > 0) {
            d = min(d, max(0.0, t.triggerInterval - (now - t.lastTriggerTime) / 1000.0))
        }
        return d
    }

    private fun execute() {
        Log.i(tag, "executor thread started")
        // executeLoop() catches errors per task; anything thrown outside that (picking the next task, or a
        // notification or screenshot from inside a catch block) used to end this thread for good: the engine kept
        // answering the app, but no task or trigger ran again until it was restarted
        while (!exit.get()) {
            try {
                executeLoop()
                break
            } catch (t: Throwable) {
                if (exit.get()) break
                Log.e(tag, "executor loop error, carrying on: ${t.message ?: t.javaClass.simpleName}", t)
                try {
                    Thread.sleep(500)
                } catch (_: InterruptedException) {
                }
            }
        }
        for (t in allTasks()) try {
            t.onDestroy()
        } catch (_: Throwable) {
        }
        Log.i(tag, "executor thread exited")
    }

    private fun executeLoop() {
        while (!exit.get()) {
            val version = synchronized(wakeLock) { wakeVersion }
            if (paused) {
                waitForActivity(1.0, version); continue
            }
            val (task, cycled, isTrigger) = nextTask()
            if (task == null) {
                waitForActivity(nextTriggerDelay(), version); continue
            }
            try {
                if (cycled) resetScene(false)
                else if (System.currentTimeMillis() - lastFrameTime > 200) resetScene(false)
                task.startTime = System.currentTimeMillis()
                task.running = true
                currentTask = task
                if (!isTrigger) {
                    host.onTaskStateChanged()
                    interaction.onRun()
                    // a one-time task started from the app: bring the game to the front (launch it if needed)
                    if (!debugMode) host.ensureGameInFront()
                } else if (inBackground()) {
                    // triggers only look at the game
                    currentTask = null
                    task.running = false
                    waitForActivity(1.0, version)
                    continue
                }
                if (cycled || frameMat == null) {
                    if (nextFrame(4.0) == null && isTrigger) {
                        triggerTaskIndex = triggerTasks.size - 1
                        continue
                    }
                }
                if (isTrigger) {
                    val rss0 = if (memProfile) rssBytes() ?: 0L else 0L
                    val triggered = truthy(task.run())
                    if (memProfile) profileMemory(task, rss0)
                    if (triggered) {
                        triggerTaskIndex = -1
                        resetScene(false)
                        continue
                    }
                } else {
                    Log.i(tag, "start one-time task ${task.displayName}")
                    val result = task.run()
                    task.disable()
                    Log.i(tag, "one-time task ${task.displayName} done")
                    if (task.exitAfterTask || task.config["Exit After Task"] == true) {
                        task.exitAfterTask = false
                        // a legacy one-time task returns null; only an explicit false is a failed run
                        if (result != false) {
                            Log.i(tag, "Successfully Executed Task, Exiting Game and App!")
                            host.notify(task.displayName, "Successfully Executed Task, Exiting Game and App!", tray = false)
                        }
                        Thread.sleep(5000)
                        host.exitGameAndApp()
                    } else {
                        host.notify(task.displayName, "Task completed")
                    }
                }
            } catch (e: TaskDisabledException) {
                if (!isTrigger) task.disable()
                Log.i(tag, "task ${task.displayName} stopped")
                host.notify(task.displayName, "Stopped", tray = false)
            } catch (e: FinishedException) {
                break
            } catch (e: Throwable) {
                task.running = false
                task.disable()
                val msg = e.message ?: e.javaClass.simpleName
                Log.e(tag, "${task.displayName} error: $msg", e)
                task.infoSet("Error", msg)
                host.notify(task.displayName, msg, error = true)
                (frameMat ?: lastFrameMat)?.let { screenshot("error/error_${task.javaClass.simpleName}_${e.javaClass.simpleName}", it) }
            } finally {
                task.running = false
                if (currentTask === task) currentTask = null
                try {
                    interaction.releaseAll()
                } catch (_: Throwable) {
                }
                if (!isTrigger) host.onTaskStateChanged()
            }
        }
    }

    // ---------------------------------------------------------------- screenshots

    /**
     * Saves [frame] asynchronously as `<screenshots>/<sub>/<yyyy-MM-dd_HH-mm-ss-SSS>_<name>_original.png` (ok-script
     * naming, see [Screenshots]); with [boxes], `..._boxed.png` with the boxes drawn is written too.
     */
    /**
     * Applied to every saved screenshot before it is written (ok-script `Screenshot.to_pil_image`: the game UID
     * blur areas, whether or not the on-screen blur is enabled). Works on the screenshot's own copy.
     */
    @Volatile
    var screenshotProcessor: ((Mat) -> Unit)? = null

    fun screenshot(name: String, frame: Mat?, boxes: List<Box>? = null) {
        val folder = screenshotsFolder ?: return
        val f = frame ?: return
        val copy = f.clone()
        val now = Date()
        val boxCopy = boxes?.map { Box(it.x, it.y, it.width, it.height, it.confidence, it.name) }
        val processor = screenshotProcessor
        screenshotWorker.execute {
            try {
                processor?.invoke(copy)
                Screenshots.save(folder, name, copy, boxCopy, now)
                pruneScreenshots(folder)
            } catch (t: Throwable) {
                Log.w(tag, "screenshot failed: $t")
            } finally {
                copy.release()
            }
        }
    }

    private var lastPrune = 0L
    private fun pruneScreenshots(folder: File) {
        val now = System.currentTimeMillis()
        if (now - lastPrune < 60_000) return
        lastPrune = now
        folder.walkTopDown().filter { it.isFile && now - it.lastModified() > 7L * 86400_000 }.forEach { it.delete() }
    }
}

private const val MB = 1024L * 1024L
/** Collect native garbage when the engine's resident memory passes this (normal live set: ~300 MB). */
const val MEM_LIMIT_BYTES = 640L * MB
