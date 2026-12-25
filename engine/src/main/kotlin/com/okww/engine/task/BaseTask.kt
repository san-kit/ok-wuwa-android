package com.okww.engine.task

import com.okww.engine.core.Anchor
import com.okww.engine.core.Box
import com.okww.engine.core.ColorRange
import com.okww.engine.core.ColorUtil
import com.okww.engine.core.Feature
import com.okww.engine.core.ImageUtil
import com.okww.engine.core.Log
import com.okww.engine.core.Match
import com.okww.engine.core.findBoxesByName
import com.okww.engine.core.findBoxesWithinBoundary
import com.okww.engine.core.findHighestConfidenceBox
import com.okww.engine.core.pyRound
import com.okww.engine.core.relativeBox
import com.okww.engine.core.sortBoxes
import com.okww.engine.core.truthy
import org.opencv.core.Mat
import org.opencv.imgproc.Imgproc

/** Named relative regions (x, y, toX, toY) like ok-script SCREEN_REGIONS. */
val SCREEN_REGIONS = mapOf(
    "full_screen" to doubleArrayOf(0.0, 0.0, 1.0, 1.0),
    "right" to doubleArrayOf(0.5, 0.0, 1.0, 1.0),
    "bottom_right" to doubleArrayOf(0.5, 0.5, 1.0, 1.0),
    "top_right" to doubleArrayOf(0.5, 0.0, 1.0, 0.5),
    "left" to doubleArrayOf(0.0, 0.0, 0.5, 1.0),
    "bottom_left" to doubleArrayOf(0.0, 0.5, 0.5, 1.0),
    "top_left" to doubleArrayOf(0.0, 0.0, 0.5, 0.5),
    "bottom" to doubleArrayOf(0.0, 0.5, 1.0, 1.0),
    "top" to doubleArrayOf(0.0, 0.0, 1.0, 0.5),
)

/**
 * Base class of all tasks (port of ok-script BaseTask + FindFeature + OCR + ExecutorOperation).
 * Feature arguments accept a String or a List<String>; OCR match accepts String (exact), Regex (search) or lists.
 */
abstract class BaseTask {
    open val name: String get() = javaClass.simpleName
    /**
     * [name] without the leading emoji of the original task names ("📅 Daily Task" -> "Daily Task"), as ok-script's
     * task page shows it (with the task icon instead). Used wherever a task name is shown: app, notifications, log.
     */
    val displayName: String get() = stripLeadingSymbols(name)
    /** Stable id used by the IPC protocol and the config file name (class name; custom scripts override it). */
    open val taskId: String get() = javaClass.simpleName
    open val description: String = ""
    open val groupName: String? = null
    open val icon: String? = null
    /** Shown in the UI; one-time tasks only. */
    open val visible: Boolean = true

    val defaultConfig = LinkedHashMap<String, Any?>()
    val configDescription = LinkedHashMap<String, String>()
    val configType = LinkedHashMap<String, ConfigType>()
    /** Global config option names shown alongside this task's settings. */
    val globalConfigNames = ArrayList<String>()

    lateinit var executor: TaskExecutor
        private set
    lateinit var config: Config
        private set
    val info = LinkedHashMap<String, Any?>()
    protected val logger by lazy { com.okww.engine.core.Logger(javaClass.simpleName) }

    @Volatile
    var enabled = false
        protected set
    @Volatile
    var paused = false
        private set
    @Volatile
    var running = false
    var startTime = 0L
    private var lastClickTime = 0L
    var exitAfterTask = false
    /** ok-script `support_schedule_task`: the task can be picked in the app's Schedule page. */
    open val supportScheduleTask: Boolean get() = false

    /** Trigger tasks are polled repeatedly while enabled (auto combat, auto pick, ...) and their enabled state persists. */
    open val isTrigger: Boolean get() = false
    /** Trigger tasks: seconds between triggers; 0 = every executor pass. */
    open var triggerInterval: Double = 0.0
    var lastTriggerTime = 0L

    /**
     * ok-script sleep_check: when >= 0, [TaskExecutor.sleep] grabs a frame and calls [sleepCheck] every
     * [sleepCheckInterval] seconds while this task is the current task (-1 = off).
     */
    open var sleepCheckInterval: Double = -1.0
    /** Seconds (epoch) of the last sleep check. */
    var lastSleepCheckTime: Double = 0.0
    /** True while [sleepCheck] runs (also set by game code to suppress nested checks). */
    var inSleepCheck: Boolean = false

    /** Called periodically during sleeps (see [sleepCheckInterval]). May throw to abort the sleep. */
    open fun sleepCheck() {}

    internal open fun attach(executor: TaskExecutor) {
        this.executor = executor
        if (isTrigger && "_enabled" !in defaultConfig) defaultConfig["_enabled"] = false
        config = Config(taskId, defaultConfig, executor.configFolder) { k, v -> validateConfig(k, v) }
        if (isTrigger) enabled = config.getBool("_enabled")
        onCreate()
    }

    fun shouldTrigger(): Boolean {
        if (triggerInterval == 0.0) return true
        val now = System.currentTimeMillis()
        if ((now - lastTriggerTime) / 1000.0 > triggerInterval) {
            lastTriggerTime = now; return true
        }
        return false
    }

    /** Attaches a helper task that is not registered with the executor (debug probes). */
    fun attachForProbe(executor: TaskExecutor) = attach(executor)

    open fun onCreate() {}
    open fun postInit() {}
    open fun onDestroy() {}
    open fun validateConfig(key: String, value: Any?): String? = null

    /** Task body. For trigger tasks, a truthy return restarts the trigger pass. */
    abstract fun run(): Any?

    // ------------------------------------------------------------------ control

    open fun enable() {
        enabled = true
        if (isTrigger) {
            config["_enabled"] = true
            executor.wakeUp()
        } else {
            infoClear()
            executor.enqueueOnetime(this)
        }
        executor.host.onTaskStateChanged()
    }

    open fun disable() {
        enabled = false
        if (isTrigger) config["_enabled"] = false else executor.removeOnetime(this)
        executor.host.onTaskStateChanged()
    }

    /** Start this task (enables it and unpauses the executor). */
    fun start() {
        executor.start()
        enable()
    }

    fun pause() {
        paused = true
        executor.host.onTaskStateChanged()
    }

    fun unpause() {
        paused = false
        executor.start()
    }

    open fun status(): String = if (isTrigger) (if (enabled) "Enabled" else "Disabled") else when {
        running && paused -> "Paused"
        running -> "Running"
        enabled -> "In Queue"
        else -> "Not Started"
    }

    // ------------------------------------------------------------------ info / logging

    fun infoClear() = synchronized(info) { info.clear() }.also { publishInfo() }
    fun infoSet(key: String, value: Any?) {
        synchronized(info) { info[key] = value }
        if (key != "Log" && key != "Error") logger.debug("info_set $key $value")
        publishInfo()
    }

    fun infoGet(key: String): Any? = synchronized(info) { info[key] }
    fun infoIncr(key: String, inc: Int = 1) = infoAdd(key, inc)
    fun infoAdd(key: String, count: Number = 1) {
        synchronized(info) {
            val cur = info[key] as? Number
            info[key] = if (count is Double || cur is Double) (cur?.toDouble() ?: 0.0) + count.toDouble() else (cur?.toInt() ?: 0) + count.toInt()
        }
        publishInfo()
    }

    fun infoAddToList(key: String, item: Any?) {
        synchronized(info) {
            @Suppress("UNCHECKED_CAST")
            val list = (info[key] as? MutableList<Any?>) ?: ArrayList<Any?>().also { info[key] = it }
            if (item is List<*>) list.addAll(item) else list.add(item)
        }
        publishInfo()
    }

    private fun publishInfo() {
        if (!::executor.isInitialized) return
        val snap = synchronized(info) { LinkedHashMap(info) }
        executor.host.onInfoChanged(name, snap)
    }

    // ok-script log_*: with notify a (tray) notification carrying [images] / the current frame ([screenshot]),
    // otherwise those frames are saved as log/log_N screenshots.

    fun logInfo(msg: String, notify: Boolean = false, images: List<Mat>? = null, screenshot: Boolean = false) {
        logger.info(msg)
        infoSet("Log", msg)
        if (notify) notification(msg, tray = true, images = images, screenshot = screenshot)
        else writeLogImages(images, screenshot)
    }

    fun logDebug(msg: String, notify: Boolean = false, images: List<Mat>? = null, screenshot: Boolean = false) {
        logger.debug(msg)
        if (notify) notification(msg, tray = true, images = images, screenshot = screenshot)
        else writeLogImages(images, screenshot)
    }

    fun logWarning(msg: String, notify: Boolean = false, images: List<Mat>? = null, screenshot: Boolean = false) {
        logger.warning(msg)
        infoSet("Warning", msg)
        if (notify) notification(msg, tray = true, images = images, screenshot = screenshot)
        else writeLogImages(images, screenshot)
    }

    /** Always records the current frame: in the notification with [notify], else as a log/log_N screenshot. */
    fun logError(msg: String, exception: Throwable? = null, notify: Boolean = false, images: List<Mat>? = null) {
        logger.error(msg, exception)
        val message = msg + (exception?.let { e -> " " + (e.message ?: e.toString()) } ?: "")
        infoSet("Error", message)
        if (notify) notification(message, error = true, tray = true, images = images, screenshot = true)
        else writeLogImages(images, true)
    }

    /**
     * ok-script `notification(message, title, error, tray=False, images, screenshot)`: a short message unless
     * [tray]. [images] and, with [screenshot], the current frame are saved as notification/notification_N
     * screenshots and attached for the external providers.
     */
    fun notification(
        message: String,
        title: String? = null,
        error: Boolean = false,
        tray: Boolean = false,
        images: List<Mat>? = null,
        screenshot: Boolean = false,
    ) {
        val frames = notificationImages(images, screenshot)
        try {
            frames.forEachIndexed { i, f -> executor.screenshot("notification/notification_${i + 1}", f) }
            executor.host.notify(title ?: name, message, error, tray, frames)
        } finally {
            frames.forEach { it.release() }
        }
    }

    /** _notification_images: copies of [images] plus the current frame when [screenshot]. */
    private fun notificationImages(images: List<Mat>?, screenshot: Boolean): List<Mat> {
        val out = ArrayList<Mat>()
        images?.forEach { if (!it.empty()) out += it.clone() }
        if (screenshot) executor.nullableFrame()?.let { if (!it.empty()) out += it.clone() }
        return out
    }

    /** _write_log_images: log/log_N screenshots. */
    private fun writeLogImages(images: List<Mat>?, screenshot: Boolean) {
        val frames = notificationImages(images, screenshot)
        try {
            frames.forEachIndexed { i, f -> executor.screenshot("log/log_${i + 1}", f) }
        } finally {
            frames.forEach { it.release() }
        }
    }

    open fun tr(message: String) = message

    fun getGlobalConfig(name: String): Config = executor.globalConfig.get(name)

    fun <T : BaseTask> getTaskByClass(cls: Class<T>): T? = executor.getTaskByClass(cls)

    // ------------------------------------------------------------------ frame / geometry

    val frame: Mat? get() = executor.frame
    fun nextFrame(): Mat? = executor.nextFrame()
    val width: Int get() = executor.frameWidth.takeIf { it > 0 } ?: (frame?.cols() ?: 0)
    val height: Int get() = executor.frameHeight.takeIf { it > 0 } ?: (frame?.rows() ?: 0)
    val screenWidth get() = width
    val screenHeight get() = height
    fun widthOfScreen(percent: Double) = (percent * width).toInt()
    fun heightOfScreen(percent: Double) = (percent * height).toInt()

    /** Optional virtual aspect ratio (e.g. 16/9) for layouts that were authored for another ratio. */
    open val supportedRatio: Double? = null

    fun outOfRatio(): Boolean {
        val r = supportedRatio ?: return false
        if (height == 0) return false
        return kotlin.math.abs(width.toDouble() / height - r) > 0.01
    }

    /**
     * Relative region -> pixel Box. When the frame is out of [supportedRatio] the coordinates are interpreted in a
     * virtual [supportedRatio] area and both corners are mapped with edge anchoring inside the UI safe area, so a
     * region keeps covering the same UI elements (ok-script maps only the top-left corner; corner mapping is what
     * makes right/centre regions usable on a wide phone screen).
     */
    fun boxOfScreen(
        x: Double, y: Double, toX: Double = 1.0, toY: Double = 1.0, width: Double = 0.0, height: Double = 0.0,
        name: String? = null, hcenter: Boolean = false, vcenter: Boolean = false, confidence: Double = 1.0,
    ): Box {
        val n = name ?: "$x $y $width $height"
        val tx = if (width == 0.0) toX else x + width
        val ty = if (height == 0.0) toY else y + height
        if (outOfRatio()) {
            executor.featureSet.hudRemap?.mapBox(null, x * 3840, y * 2160, (tx - x) * 3840, (ty - y) * 2160, this.width, this.height)
                ?.let { return Box(it.x, it.y, it.width, it.height, confidence, n) }
            val (x1, y1) = mapRelativePoint(x, y, hcenter, vcenter)
            val (x2, y2) = mapRelativePoint(tx, ty, hcenter, vcenter)
            return Box(x1, y1, kotlin.math.max(1, x2 - x1), kotlin.math.max(1, y2 - y1), confidence, n)
        }
        return relativeBox(this.width, this.height, x, y, tx, ty, 0.0, 0.0, n, confidence)
    }

    /** Left/right UI safe-area insets in frame pixels. */
    fun uiInsets(): Pair<Double, Double> =
        executor.featureSet.uiInsetLeft * width to executor.featureSet.uiInsetRight * width

    /** A relative (virtual [supportedRatio]) point -> frame pixels, edge anchored inside the UI safe area. */
    fun mapRelativePoint(x: Double, y: Double, hcenter: Boolean = false, vcenter: Boolean = false): Pair<Int, Int> {
        if (!outOfRatio()) return pyRound(x * width) to pyRound(y * height)
        val shouldWidth = supportedRatio!! * height
        val (il, ir) = uiInsets()
        val scale = Anchor.scaleFor(width, height, pyRound(shouldWidth), height, il, ir)
        val px = Anchor.scaleByAnchor(x * shouldWidth, shouldWidth, width.toDouble(), scale, hcenter, il, ir)
        val py = Anchor.scaleByAnchor(y * height, height.toDouble(), height.toDouble(), scale, vcenter)
        return px to py
    }

    fun boxInHorizontalCenter(box: Box, offPercent: Double = 0.02): Boolean =
        kotlin.math.abs(box.x + box.width / 2.0 - width / 2.0) / width < offPercent

    fun getBoxByName(name: Any): Box {
        if (name is Box) return name
        val n = name.toString()
        SCREEN_REGIONS[n]?.let { return boxOfScreen(it[0], it[1], it[2], it[3], name = n) }
        frame // make sure the feature set knows the frame size
        executor.featureSet.getBox(n)?.let { return it }
        throw IllegalArgumentException("No box found for category $n")
    }

    fun featureExists(name: String) = executor.featureSet.featureExists(name)

    fun getFeatureByName(name: String): Feature? {
        frame
        return executor.featureSet.getFeature(name)
    }

    // ------------------------------------------------------------------ template matching

    @Suppress("UNCHECKED_CAST")
    private fun names(feature: Any?): List<String>? = when (feature) {
        null -> null
        is String -> listOf(feature)
        is List<*> -> feature as List<String>
        is Array<*> -> feature.map { it.toString() }
        else -> listOf(feature.toString())
    }

    fun findFeature(
        feature: Any? = null, horizontalVariance: Double = 0.0, verticalVariance: Double = 0.0, threshold: Double = 0.0,
        useGrayScale: Boolean = false, x: Double = -1.0, y: Double = -1.0, toX: Double = -1.0, toY: Double = -1.0,
        width: Double = -1.0, height: Double = -1.0, box: Any? = null, cannyLower: Int = 0, cannyHigher: Int = 0,
        frameProcessor: ((Mat) -> Mat)? = null, template: Mat? = null, matchMethod: Int = Imgproc.TM_CCOEFF_NORMED,
        maskFunction: ((Mat) -> Mat)? = null, frame: Mat? = null, limit: Int = 0, targetHeight: Int = 0,
    ): MutableList<Box> {
        val image = frame ?: this.frame ?: return mutableListOf()
        executor.featureSet.checkSize(executor.frameWidth.takeIf { it > 0 } ?: image.cols(), executor.frameHeight.takeIf { it > 0 } ?: image.rows())
        val b = when (box) {
            null -> null; is Box -> box; else -> getBoxByName(box)
        }
        val n = names(feature)
        return executor.featureSet.findFeature(
            image, n, horizontalVariance, verticalVariance, threshold, useGrayScale, x, y, toX, toY, width, height,
            b, cannyLower, cannyHigher, frameProcessor, template, maskFunction, matchMethod, limit, targetHeight,
            nameForTemplate = (feature as? String)
        )
    }

    fun findOne(
        feature: Any? = null, horizontalVariance: Double = 0.0, verticalVariance: Double = 0.0, threshold: Double = 0.0,
        useGrayScale: Boolean = false, box: Any? = null, cannyLower: Int = 0, cannyHigher: Int = 0,
        frameProcessor: ((Mat) -> Mat)? = null, template: Mat? = null, maskFunction: ((Mat) -> Mat)? = null,
        frame: Mat? = null, matchMethod: Int = Imgproc.TM_CCOEFF_NORMED, limit: Int = 1, targetHeight: Int = 0,
        x: Double = -1.0, y: Double = -1.0, toX: Double = -1.0, toY: Double = -1.0, width: Double = -1.0, height: Double = -1.0,
    ): Box? {
        val boxes = findFeature(
            feature, horizontalVariance, verticalVariance, threshold, useGrayScale, x, y, toX, toY, width, height, box,
            cannyLower, cannyHigher, frameProcessor, template, matchMethod, maskFunction, frame, limit, targetHeight
        )
        if (boxes.size > 1) logger.debug("find_one:found $feature too many ${boxes.size}")
        return findHighestConfidenceBox(boxes)
    }

    fun waitFeature(
        feature: Any, horizontalVariance: Double = 0.0, verticalVariance: Double = 0.0, threshold: Double = 0.0,
        timeOut: Double = 0.0, preAction: (() -> Unit)? = null, postAction: (() -> Unit)? = null,
        useGrayScale: Boolean = false, box: Any? = null, raiseIfNotFound: Boolean = false, cannyLower: Int = 0,
        cannyHigher: Int = 0, settleTime: Double = -1.0, frameProcessor: ((Mat) -> Mat)? = null, targetHeight: Int = 0,
    ): Box? = waitUntil(
        {
            findOne(
                feature, horizontalVariance, verticalVariance, threshold, useGrayScale = useGrayScale, box = box,
                cannyLower = cannyLower, cannyHigher = cannyHigher, frameProcessor = frameProcessor, targetHeight = targetHeight
            )
        }, timeOut, preAction, postAction, settleTime, raiseIfNotFound
    )

    fun waitClickFeature(
        feature: Any, horizontalVariance: Double = 0.0, verticalVariance: Double = 0.0, threshold: Double = 0.0,
        relativeX: Double = 0.5, relativeY: Double = 0.5, timeOut: Double = 0.0, preAction: (() -> Unit)? = null,
        postAction: (() -> Unit)? = null, box: Any? = null, raiseIfNotFound: Boolean = true, useGrayScale: Boolean = false,
        cannyLower: Int = 0, cannyHigher: Int = 0, clickAfterDelay: Double = 0.0, settleTime: Double = -1.0,
        afterSleep: Double = 0.0, targetHeight: Int = 0,
    ): Boolean {
        val found = waitUntil(
            {
                findOne(
                    feature, horizontalVariance, verticalVariance, threshold, box = box, useGrayScale = useGrayScale,
                    cannyLower = cannyLower, cannyHigher = cannyHigher, targetHeight = targetHeight
                )
            }, timeOut, preAction, postAction, settleTime, raiseIfNotFound
        )
        if (found != null) {
            if (clickAfterDelay > 0) sleep(clickAfterDelay)
            clickBox(found, relativeX, relativeY, afterSleep = afterSleep)
            return true
        }
        return false
    }

    fun findBestMatchInBox(box: Box, toFind: List<String>, threshold: Double, useGrayScale: Boolean = false,
                           cannyLower: Int = 0, cannyHigher: Int = 0, frameProcessor: ((Mat) -> Mat)? = null,
                           maskFunction: ((Mat) -> Mat)? = null): Box? {
        var best: Box? = null
        for (n in toFind) {
            val f = findOne(n, box = box, threshold = threshold, useGrayScale = useGrayScale, cannyLower = cannyLower,
                cannyHigher = cannyHigher, frameProcessor = frameProcessor, maskFunction = maskFunction)
            if (f != null && f.confidence > (best?.confidence ?: 0.0)) best = f
        }
        return best
    }

    fun findFirstMatchInBox(box: Box, toFind: List<String>, threshold: Double, useGrayScale: Boolean = false,
                            cannyLower: Int = 0, cannyHigher: Int = 0, frameProcessor: ((Mat) -> Mat)? = null,
                            maskFunction: ((Mat) -> Mat)? = null): Box? {
        for (n in toFind) {
            findOne(n, box = box, threshold = threshold, useGrayScale = useGrayScale, cannyLower = cannyLower,
                cannyHigher = cannyHigher, frameProcessor = frameProcessor, maskFunction = maskFunction)?.let { return it }
        }
        return null
    }

    fun calculateColorPercentage(color: ColorRange, box: Any): Double {
        val b = getBoxByName(box).copy()
        val f = frame ?: return 0.0
        val p = ColorUtil.calculateColorPercentage(f, color, b)
        b.confidence = p
        return p
    }

    // ------------------------------------------------------------------ OCR

    fun ocr(
        x: Double = 0.0, y: Double = 0.0, toX: Double = 1.0, toY: Double = 1.0, match: Any? = null,
        width: Double = 0.0, height: Double = 0.0, box: Any? = null, name: String? = null, threshold: Double = 0.0,
        frame: Mat? = null, targetHeight: Int = 0, useGrayscale: Boolean = false, log: Boolean = false,
        frameProcessor: ((Mat) -> Mat)? = null, det: Boolean = true,
    ): MutableList<Box> {
        val image = frame ?: this.frame ?: return mutableListOf()
        val ocrLib = executor.ocr ?: run {
            logger.warning("OCR not available"); return mutableListOf()
        }
        val region: Box = when (box) {
            null -> boxOfScreen(x, y, toX, toY, width, height, name)
            is Box -> box
            else -> getBoxByName(box)
        }
        val th = if (threshold == 0.0) 0.2 else threshold
        val matcher = Match.of(match)
        if (region.name == null && matcher != null) region.name = matcher.toString()
        // Every intermediate Mat is released at the end (a full-screen crop is a 7.7 MB copy of the frame).
        val temps = ArrayList<Mat>(4)
        fun keep(m: Mat): Mat = m.also { if (it !== image && temps.none { t -> t === it }) temps += it }
        val detected = ArrayList<Box>()
        try {
        var crop = keep(ImageUtil.crop(image, region))
        if (crop.empty()) return mutableListOf()
        if (useGrayscale) {
            val g = keep(ImageUtil.toGray(crop))
            val c = keep(Mat()); Imgproc.cvtColor(g, c, Imgproc.COLOR_GRAY2BGR); crop = c
        }
        val (scaled, sf) = ImageUtil.resizeForTarget(crop, image.rows(), targetHeight)
        var input = keep(scaled)
        if (frameProcessor != null) {
            input = keep(frameProcessor(input))
            if (input.channels() == 1) {
                val c = keep(Mat()); Imgproc.cvtColor(input, c, Imgproc.COLOR_GRAY2BGR); input = c
            }
        }
        val ox = kotlin.math.max(0, region.x)
        val oy = kotlin.math.max(0, region.y)
        if (det) {
            for (line in ocrLib.ocr(input)) {
                if (line.width <= 0 || line.height <= 0) continue
                if (line.confidence >= th) {
                    val b = Box(line.x, line.y, line.width, line.height, line.confidence, line.text)
                    if (sf != 1.0) {
                        b.x = pyRound(b.x / sf); b.y = pyRound(b.y / sf)
                        b.width = pyRound(b.width / sf); b.height = pyRound(b.height / sf)
                    }
                    b.x += ox; b.y += oy
                    detected += b
                }
            }
        } else {
            val r = ocrLib.recognize(listOf(input)).firstOrNull()
            if (r != null && r.first.trim().isNotEmpty() && r.second >= th) {
                detected += Box(region.x, region.y, region.width, region.height, r.second, r.first)
            }
        }
        } finally {
            for (m in temps) m.release()
        }
        fixTexts(detected)
        val result = if (matcher != null) findBoxesByName(detected, matcher).toMutableList() else detected
        sortBoxes(result)
        if (log) logInfo("ocr result ${region.name}: $result (all: $detected)")
        return result
    }

    protected open fun fixTexts(boxes: MutableList<Box>) {
        for (b in boxes) {
            var n = b.name?.trim() ?: continue
            n = executor.textFix[n] ?: n
            b.name = n
        }
    }

    fun addTextFix(fix: Map<String, String>) {
        executor.textFix.putAll(fix)
    }

    fun waitOcr(
        x: Double = 0.0, y: Double = 0.0, toX: Double = 1.0, toY: Double = 1.0, width: Double = 0.0, height: Double = 0.0,
        name: String? = null, box: Any? = null, match: Any? = null, threshold: Double = 0.0, targetHeight: Int = 0,
        timeOut: Double = 0.0, postAction: (() -> Unit)? = null, raiseIfNotFound: Boolean = false, log: Boolean = false,
        settleTime: Double = -1.0, det: Boolean = true, frameProcessor: ((Mat) -> Mat)? = null,
    ): List<Box>? = waitUntil(
        {
            ocr(x, y, toX, toY, match, width, height, box, name, threshold, null, targetHeight, log = log, det = det, frameProcessor = frameProcessor)
                .takeIf { it.isNotEmpty() }
        },
        timeOut, null, postAction, settleTime, raiseIfNotFound
    )

    fun waitClickOcr(
        x: Double = 0.0, y: Double = 0.0, toX: Double = 1.0, toY: Double = 1.0, width: Double = 0.0, height: Double = 0.0,
        box: Any? = null, name: String? = null, match: Any? = null, threshold: Double = 0.0, targetHeight: Int = 0,
        timeOut: Double = 0.0, postAction: (() -> Unit)? = null, raiseIfNotFound: Boolean = false, log: Boolean = false,
        afterSleep: Double = 0.0, recheckTime: Double = 0.0, settleTime: Double = -1.0,
    ): List<Box>? {
        var result = waitOcr(x, y, toX, toY, width, height, name, box, match, threshold, targetHeight, timeOut, postAction, raiseIfNotFound, log, settleTime)
        if (recheckTime > 0) {
            sleep(1.0)
            result = ocr(x, y, toX, toY, match, width, height, box, name, threshold, null, targetHeight, log = log)
        }
        if (!result.isNullOrEmpty()) {
            clickBox(result, afterSleep = afterSleep)
            return result
        }
        logger.warning("wait ocr no box $x $y $toX $toY $match")
        return null
    }

    /** Filter [boxes] by name/regex and boundary (ok-script find_boxes). */
    fun findBoxes(boxes: List<Box>?, match: Any? = null, boundary: Any? = null): List<Box> {
        if (boxes == null) return emptyList()
        var r = if (match != null) findBoxesByName(boxes, match) else boxes
        if (boundary != null) r = findBoxesWithinBoundary(r, getBoxByName(boundary))
        return r
    }

    // ------------------------------------------------------------------ waiting

    fun <T> waitUntil(
        condition: () -> T?, timeOut: Double = 0.0, preAction: (() -> Unit)? = null, postAction: (() -> Unit)? = null,
        settleTime: Double = -1.0, raiseIfNotFound: Boolean = false, refreshFrame: Boolean = true,
    ): T? = executor.waitCondition(condition, timeOut, preAction, postAction, settleTime, raiseIfNotFound, refreshFrame)

    open fun sleep(timeout: Double): Boolean {
        executor.sleep(timeout)
        return true
    }

    // ------------------------------------------------------------------ input

    protected fun checkInterval(interval: Double): Boolean {
        if (interval <= 0) return true
        val now = System.currentTimeMillis()
        if ((now - lastClickTime) / 1000.0 < interval) return false
        lastClickTime = now
        return true
    }

    /**
     * Python click(): relative when 0<x<1 or 0<y<1, absolute frame pixels otherwise.
     */
    open fun click(
        x: Double = -1.0, y: Double = -1.0, moveBack: Boolean = false, name: String? = null, interval: Double = -1.0,
        move: Boolean = true, downTime: Double = 0.02, afterSleep: Double = 0.0, key: String = "left",
        hcenter: Boolean = false, vcenter: Boolean = false,
    ): Boolean {
        if ((x > 0 && x < 1) || (y > 0 && y < 1)) {
            return clickRelative(x, y, moveBack, hcenter, vcenter, move, afterSleep, name, interval, downTime, key)
        }
        if (!checkInterval(interval)) {
            executor.resetScene(); return false
        }
        executor.checkEnabled()
        executor.interaction.click(x.toInt(), y.toInt(), downTime, key)
        if (name != null) logger.info("${key}_click $name (${x.toInt()}, ${y.toInt()}) after_sleep $afterSleep")
        if (afterSleep > 0) sleep(afterSleep)
        executor.resetScene()
        return true
    }

    fun click(box: Box?, afterSleep: Double = 0.0, downTime: Double = 0.01, relativeX: Double = 0.5, relativeY: Double = 0.5) =
        clickBox(box, relativeX, relativeY, afterSleep = afterSleep, downTime = downTime) == true

    fun click(boxes: List<Box>?, afterSleep: Double = 0.0) = clickBox(boxes, afterSleep = afterSleep) == true

    fun clickRelative(
        x: Double, y: Double, moveBack: Boolean = false, hcenter: Boolean = false, vcenter: Boolean = false,
        move: Boolean = true, afterSleep: Double = 0.0, name: String? = null, interval: Double = -1.0,
        downTime: Double = 0.02, key: String = "left",
    ): Boolean {
        val (px, py) = mapRelativePoint(x, y, hcenter, vcenter)
        return click(px.toDouble().coerceAtLeast(1.0), py.toDouble().coerceAtLeast(1.0), moveBack, name ?: "relative($x,$y)", interval, move, downTime, afterSleep, key)
    }

    fun clickBox(
        box: Any?, relativeX: Double = 0.5, relativeY: Double = 0.5, raiseIfNotFound: Boolean = false,
        moveBack: Boolean = false, move: Boolean = true, downTime: Double = 0.01, afterSleep: Double = 1.0,
    ): Boolean? {
        val b: Box? = when (box) {
            null -> null
            is Box -> box
            is List<*> -> box.firstOrNull() as Box?
            is String -> getBoxByName(box)
            else -> null
        }
        if (b == null) {
            logger.error("click_box box is None")
            if (raiseIfNotFound) throw IllegalStateException("click_box box is None")
            return null
        }
        val (x, y) = b.relativeWithVariance(relativeX, relativeY)
        return click(x.toDouble().coerceAtLeast(1.0), y.toDouble().coerceAtLeast(1.0), moveBack, b.name, -1.0, move, downTime, afterSleep)
    }

    open fun middleClick(x: Double = -1.0, y: Double = -1.0, downTime: Double = 0.02, afterSleep: Double = 0.0, interval: Double = -1.0) =
        click(x, y, downTime = downTime, afterSleep = afterSleep, key = "middle", interval = interval)

    fun rightClick(x: Double = -1.0, y: Double = -1.0, downTime: Double = 0.02, afterSleep: Double = 0.0) =
        click(x, y, downTime = downTime, afterSleep = afterSleep, key = "right")

    fun mouseDown(x: Int = -1, y: Int = -1, key: String = "left") {
        executor.resetScene()
        executor.interaction.mouseDown(x, y, key)
    }

    fun mouseUp(key: String = "left") {
        executor.interaction.mouseUp(key)
        executor.resetScene()
    }

    fun swipe(fromX: Int, fromY: Int, toX: Int, toY: Int, duration: Double = 0.5, afterSleep: Double = 0.1, settleTime: Double = 0.0) {
        executor.resetScene()
        executor.interaction.swipe(fromX, fromY, toX, toY, (duration * 1000).toInt(), settleTime)
        sleep(afterSleep)
    }

    fun swipeRelative(fromX: Double, fromY: Double, toX: Double, toY: Double, duration: Double = 0.5, settleTime: Double = 0.0) =
        swipe((width * fromX).toInt(), (height * fromY).toInt(), (width * toX).toInt(), (height * toY).toInt(), duration, settleTime = settleTime)

    fun scroll(x: Int, y: Int, count: Int) {
        executor.interaction.scroll(x, y, count)
        executor.resetScene()
    }

    fun scrollRelative(x: Double, y: Double, count: Int) = scroll((width * x).toInt(), (height * y).toInt(), count)

    open fun sendKey(key: String, downTime: Double = 0.02, interval: Double = -1.0, afterSleep: Double = 0.0): Boolean {
        if (!checkInterval(interval)) {
            executor.resetScene(); return false
        }
        executor.resetScene()
        executor.interaction.sendKey(key, downTime)
        if (afterSleep > 0) sleep(afterSleep)
        return true
    }

    open fun sendKeyDown(key: String, afterSleep: Double = 0.0) {
        executor.resetScene()
        executor.interaction.sendKeyDown(key)
        if (afterSleep > 0) sleep(afterSleep)
    }

    open fun sendKeyUp(key: String, afterSleep: Double = 0.0) {
        executor.resetScene()
        executor.interaction.sendKeyUp(key)
        if (afterSleep > 0) sleep(afterSleep)
    }

    open fun back(afterSleep: Double = 0.0) {
        executor.interaction.back()
        if (afterSleep > 0) sleep(afterSleep)
    }

    fun screenshot(name: String, frame: Mat? = null) = executor.screenshot(name, frame ?: this.frame)

    /** Debug overlay hook (boxes are logged at debug level). */
    open fun drawBoxes(featureName: String? = null, boxes: Any? = null, color: String = "red") {}

    fun isTruthy(v: Any?) = truthy(v)

    override fun toString() = name
}

/** A plain trigger task (see [BaseTask.isTrigger]); tasks with richer bases override `isTrigger` instead. */
abstract class TriggerTask : BaseTask() {
    override val isTrigger: Boolean get() = true
}

/** Log helper available everywhere in task code. */
fun logD(tag: String, msg: String) = Log.d(tag, msg)

/** Removes leading emoji/symbols (and the joiners, variation selectors and spaces around them) from [s]. */
fun stripLeadingSymbols(s: String): String {
    var i = 0
    while (i < s.length) {
        val cp = s.codePointAt(i)
        val t = Character.getType(cp)
        val symbol = t == Character.OTHER_SYMBOL.toInt() || t == Character.MODIFIER_SYMBOL.toInt() ||
            t == Character.NON_SPACING_MARK.toInt() || t == Character.ENCLOSING_MARK.toInt() ||
            t == Character.FORMAT.toInt() || t == Character.SURROGATE.toInt() || Character.isWhitespace(cp)
        if (!symbol) break
        i += Character.charCount(cp)
    }
    return s.substring(i).ifEmpty { s }
}
