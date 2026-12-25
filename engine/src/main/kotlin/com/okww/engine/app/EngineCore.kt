package com.okww.engine.app

import com.okww.engine.core.Box
import com.okww.engine.core.FeatureSet
import com.okww.engine.core.ImageUtil
import com.okww.engine.core.Log
import com.okww.engine.core.LogLevel
import com.okww.engine.core.LogRecord
import com.okww.engine.core.LogSink
import com.okww.engine.core.TemplateSource
import com.okww.engine.core.BlurOverlayProcessor
import com.okww.engine.core.Blur
import com.okww.engine.script.CompileError
import com.okww.engine.script.RecordLoop
import com.okww.engine.script.ScriptLibrary
import com.okww.engine.script.ScriptManager
import com.okww.engine.script.ScriptSource
import com.okww.engine.script.TemplateCommands
import com.okww.engine.script.TemplateStore
import com.okww.engine.script.TouchRecorder
import com.okww.engine.task.BaseTask
import com.okww.engine.task.CaptureSource
import com.okww.engine.task.Config
import com.okww.engine.task.ConfigType
import com.okww.engine.task.EngineHost
import com.okww.engine.task.GlobalConfig
import com.okww.engine.task.ObjectDetector
import com.okww.engine.task.TaskExecutor
import com.okww.engine.task.TextRecognizer
import com.okww.engine.task.TouchDevice
import com.okww.engine.ww.WWGame
import com.okww.engine.ww.MobileInteraction
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.opencv.core.Mat
import org.opencv.imgproc.Imgproc
import java.io.File
import java.util.Base64
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/** Platform services the engine needs from its host process (Android root process or desktop harness). */
interface Platform {
    val versionName: String
    val versionCode: Int
    val apkPath: String
    val apkMtime: Long
    val pid: Long
    fun isAppInFront(pkg: String): Boolean
    /** The app is in front and actually on screen (screen on, not locked); ok-script's "game window visible". */
    fun isAppVisible(pkg: String): Boolean = isAppInFront(pkg)
    /**
     * Draws the Basic Options › Enable Blur patches over the game (coordinates in a [frameWidth]x[frameHeight] frame).
     * false if the host cannot: the app's overlay window draws them then (`blur` event).
     */
    fun showBlurPatches(frameWidth: Int, frameHeight: Int, patches: List<com.okww.engine.core.Blur.Patch>): Boolean = false
    fun clearBlurPatches() {}
    fun launchApp(pkg: String): Boolean
    /** Closes the app (force-stop). */
    fun forceStopApp(pkg: String): Boolean = false
    /** Process id of the app (null if not running or unknown). */
    fun appPid(pkg: String): Long? = null
    fun captureInfo(): Map<String, Any?> = emptyMap()
    /** Called after the engine was asked to shut down (exit the process). */
    fun exit() {}
}

/**
 * Wires capture + touch + recognition + the WW task set into a [TaskExecutor] and exposes the IPC command set.
 * Shared by the Android root engine (ServerMain) and the desktop harness.
 */
class EngineCore(
    val platform: Platform,
    val capture: CaptureSource,
    val touch: TouchDevice,
    templateSources: List<TemplateSource>,
    val dataDir: File,
    ocrProvider: () -> TextRecognizer?,
    detectorProvider: () -> ObjectDetector?,
) : EngineHost {
    private val tag = "Engine"
    private val events = java.util.concurrent.CopyOnWriteArrayList<(String, JsonElement) -> Unit>()
    private val logRing = ArrayDeque<LogRecord>()
    private val logRingMax = 1500
    private val scheduler = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "engine-events").apply { isDaemon = true } }
    private var pendingState: ScheduledFuture<*>? = null
    private val startTime = System.currentTimeMillis()

    val globalConfig = GlobalConfig(File(dataDir, "configs"))
    val featureSet = FeatureSet(
        templateSources,
        defaultHorizontalVariance = 0.002,
        defaultVerticalVariance = 0.002,
        defaultThreshold = 0.8,
        featureProcessor = WWGame::processFeature,
        hcenterFeatures = WWGame.hcenterFeatures,
        vcenterFeatures = WWGame.vcenterFeatures,
    )
    val interaction = MobileInteraction(touch)
    val executor: TaskExecutor
    /** Custom script tasks (`<dataDir>/ok_tasks/<name>.js`). */
    val scripts: ScriptManager
    /** Templates page: screenshots + COCO boxes in `<dataDir>/ok_templates`, exported to `ok_tasks/assets/templates`. */
    val templates: TemplateCommands by lazy {
        TemplateCommands(
            TemplateStore(File(dataDir, "ok_templates")), File(dataDir, "ok_tasks/assets/templates"), featureSet,
            frame = { latestFrame() }, processor = ::blurScreenshot,
        )
    }
    /** Diagnosis page: capture, full-frame OCR, thread dumps and the screenshots viewer. */
    val diagnosis: DiagnosisCommands by lazy {
        DiagnosisCommands(
            File(dataDir, "screenshots"), File(dataDir, "logs"), { latestFrame() }, { executor.ocr }, ::blurScreenshot,
        )
    }
    private val recorder by lazy {
        TouchRecorder(inFront = { platform.isAppInFront(gamePackage) }, rotation = { touch.displayRotation })
    }

    /** The app's overlay window shows the blur patches (the platform could not draw them itself). */
    @Volatile
    private var appBlurShown = false

    /**
     * Basic Options › Enable Blur (ok-script BlurOverlayProcessor). The platform draws the patches (root engine: opaque
     * layers that let touches through); if it cannot, the app's overlay window does.
     */
    private val blur by lazy {
        BlurOverlayProcessor(
        area = WWGame::blurArea,
        enabled = { basicOption(WWGame.ENABLE_BLUR) == true },
        algorithm = { basicOption(WWGame.BLUR_ALGORITHM) as? String ?: Blur.DEFAULT_ALGORITHM },
        interval = { (basicOption(WWGame.BLUR_INTERVAL) as? Number)?.toDouble() ?: 1.0 },
        emitPatches = emit@{ w, h, patches ->
            if (platform.showBlurPatches(w, h, patches)) {
                if (appBlurShown) {
                    appBlurShown = false
                    emit("blurClear", JsonObject(emptyMap()))
                }
                return@emit
            }
            appBlurShown = true
            emit("blur", buildJsonObject {
                put("width", w); put("height", h)
                put("patches", JsonArray(patches.map { p ->
                    buildJsonObject {
                        put("x", p.x); put("y", p.y); put("width", p.width); put("height", p.height)
                        put("png", Base64.getEncoder().encodeToString(ImageUtil.encodePng(p.mat)))
                    }
                }))
            })
        },
        clearPatches = {
            platform.clearBlurPatches()
            appBlurShown = false
            emit("blurClear", JsonObject(emptyMap()))
        },
        )
    }

    init {
        File(dataDir, "logs").mkdirs()
        Log.addSink(Log.FileSink(File(dataDir, "logs")))
        Log.addSink(LogSink { r ->
            if (r.level >= LogLevel.INFO) {
                synchronized(logRing) {
                    logRing.addLast(r)
                    while (logRing.size > logRingMax) logRing.removeFirst()
                }
                emit("log", logJson(r))
            }
        })
        for (o in WWGame.globalOptions()) globalConfig.register(o)
        globalConfig.register(NotificationOption.option())
        executor = TaskExecutor(
            capture = capture,
            interaction = interaction,
            featureSet = featureSet,
            ocrProvider = ocrProvider,
            detectorProvider = detectorProvider,
            globalConfig = globalConfig,
            configFolder = File(dataDir, "configs"),
            screenshotsFolder = File(dataDir, "screenshots"),
            host = this,
        )
        val (onetime, trigger) = WWGame.createTasks()
        executor.registerTasks(onetime, trigger)
        scripts = ScriptManager(File(dataDir, "ok_tasks"), executor)
        try {
            scripts.reload()
        } catch (t: Throwable) {
            Log.e(tag, "loading custom scripts failed", t)
        }
        WWGame.applyLayout(globalConfig, interaction, featureSet, landscapeDisplayWidth())
        executor.blurProcessor = blur
        executor.screenshotProcessor = ::blurScreenshot
        applyBasicOptions()
        executor.startThread()
        // trigger tasks that were enabled last time run right away
        if (trigger.any { it.enabled }) executor.start()
        // game window monitor (ok-script watches the game window the whole time, not only while tasks run):
        // process every 3 s; visibility twice a second while the blur is on (the patches sit above every window, so
        // they must go as soon as the game leaves the screen)
        var tick = 0
        scheduler.scheduleWithFixedDelay({
            try {
                if (basicOption(WWGame.ENABLE_BLUR) == true) blur.setVisible(platform.isAppVisible(gamePackage))
                else blur.setVisible(false)
                if (tick++ % 6 == 0) checkGameProcess()
            } catch (t: Throwable) {
                Log.w(tag, "game monitor failed: $t")
            }
        }, 5000, 500, TimeUnit.MILLISECONDS)
    }

    /**
     * ok-script blurs the game UID (`blur_area`) in every screenshot it saves (task screenshots, Templates page),
     * independent of Basic Options › Enable Blur, using the configured Blur Algorithm.
     */
    private fun blurScreenshot(frame: Mat) {
        val algorithm = basicOption(WWGame.BLUR_ALGORITHM) as? String ?: Blur.DEFAULT_ALGORITHM
        Blur.apply(frame, Blur.rects(WWGame::blurArea, frame.cols(), frame.rows()), algorithm)
    }

    /** A second, never-started executor in debug mode for evaluating probes from IPC threads (shares OCR/YOLO). */
    val probeExecutor: TaskExecutor by lazy {
        TaskExecutor(
            capture = capture, interaction = interaction, featureSet = featureSet,
            ocrProvider = { executor.ocr }, detectorProvider = { executor.detector },
            globalConfig = globalConfig, configFolder = null, screenshotsFolder = File(dataDir, "screenshots"), host = this,
        ).apply {
            debugMode = true
            screenshotProcessor = ::blurScreenshot
        }
    }

    // ------------------------------------------------------------------ events

    fun addEventListener(l: (String, JsonElement) -> Unit) {
        events += l
    }

    private fun emit(event: String, data: JsonElement) {
        for (l in events) try {
            l(event, data)
        } catch (_: Throwable) {
        }
    }

    private val notifier by lazy {
        Notifier({ runCatching { globalConfig.get(NotificationOption.NAME) }.getOrNull() }, imageProcessor = ::blurScreenshot)
    }

    override fun notify(title: String, message: String, error: Boolean, tray: Boolean, images: List<Mat>) {
        emit("notify", buildJsonObject {
            put("title", title); put("message", message); put("error", error); put("tray", tray)
        })
        notifier.submit(title, message, images)
    }

    override fun onTaskStateChanged() {
        synchronized(this) {
            if (pendingState != null) return
            pendingState = scheduler.schedule({
                synchronized(this) { pendingState = null }
                emit("state", stateJson())
            }, 200, TimeUnit.MILLISECONDS)
        }
    }

    override fun onInfoChanged(taskName: String, info: Map<String, Any?>) {
        val task = executor.allTasks().firstOrNull { it.name == taskName } ?: return
        emit("info", buildJsonObject {
            put("task", taskId(task))
            put("info", Config.toJsonElement(info))
        })
    }

    override fun isGameInFront(): Boolean = gameInFrontCached()

    override fun ensureGameInFront(): Boolean {
        if (gameInFrontCached(force = true)) return true
        if (!WWGame.launchGameIfNotRunning(globalConfig)) return false
        Log.i(tag, "game not in front, launching $gamePackage")
        if (platform.appPid(gamePackage) == null) com.okww.engine.ww.WWGlobals.markGameStarting()
        lastRelaunch = System.currentTimeMillis()
        platform.launchApp(gamePackage)
        return false
    }

    private var lastGameCheck = 0L
    private var lastRelaunch = 0L
    private var gameDeadChecks = 0

    /**
     * A one-time task waits for the game: if the game died meanwhile (no process on two checks, or a new process that
     * has not shown its HUD yet: a crash, a BACK on its login screen), start it again (Game › Launch Game If Not
     * Running). A game the user merely switched away from is never pulled back to the front.
     */
    override fun onGameInBackground(task: com.okww.engine.task.BaseTask) {
        val now = System.currentTimeMillis()
        if (now - lastGameCheck < 3_000) return
        lastGameCheck = now
        if (!WWGame.launchGameIfNotRunning(globalConfig)) return
        val pid = try {
            platform.appPid(gamePackage)
        } catch (t: Throwable) {
            return
        }
        gameDeadChecks = if (pid == null) gameDeadChecks + 1 else 0
        val died = gameDeadChecks >= 2 || (pid != null && com.okww.engine.ww.WWGlobals.gameStarting())
        if (!died || now - lastRelaunch < 30_000) return
        lastRelaunch = now
        Log.i(tag, "the game closed while ${task.displayName} was running, starting it again")
        if (pid == null) com.okww.engine.ww.WWGlobals.markGameStarting()
        platform.launchApp(gamePackage)
    }

    val gamePackage: String get() = WWGame.gamePackage(globalConfig)

    /**
     * Width of the display in landscape, the game's orientation: the UI safe-area insets are screen pixels of the
     * landscape game. (The engine may start while the launcher shows in portrait.)
     */
    private fun landscapeDisplayWidth() = maxOf(touch.displayWidth, touch.displayHeight)

    @Volatile
    private var inFrontAt = 0L
    @Volatile
    private var inFront = false
    @Volatile
    private var gamePid: Long? = null
    /** Last game process seen (a single failed `pidof` does not clear it). */
    private var lastGamePid: Long? = null
    /** A check found no game process (so the next one that shows up was started while we watched). */
    private var gameAbsentSeen = false

    private fun gameInFrontCached(force: Boolean = false): Boolean {
        val now = System.currentTimeMillis()
        if (force || now - inFrontAt > 2000) {
            inFrontAt = now
            inFront = try {
                platform.isAppInFront(gamePackage)
            } catch (t: Throwable) {
                true
            }
            checkGameProcess()
        }
        return inFront
    }

    /** A new game process (restart, crash) must log in again: reset the login state like ok-ww on a new window. */
    @Synchronized
    private fun checkGameProcess() {
        val pid = try {
            platform.appPid(gamePackage)
        } catch (t: Throwable) {
            return
        }
        val old = gamePid
        gamePid = pid
        if (old != null && pid != old) {
            Log.i(tag, "game process changed ($old -> $pid), login needed")
            com.okww.engine.ww.WWGlobals.loggedIn = false
        }
        if (pid == null) {
            gameAbsentSeen = true
        } else {
            // launched or restarted while we watched (not a game that was already running when the engine started)
            if (pid != lastGamePid && (lastGamePid != null || gameAbsentSeen)) {
                Log.i(tag, "game process $pid started")
                com.okww.engine.ww.WWGlobals.markGameStarting()
            }
            lastGamePid = pid
        }
        // exited: seen running before, now missing on two checks in a row (one failed `pidof` is not an exit)
        if (pid != null) {
            gameSeen = true
            gameMissing = 0
        } else if (gameSeen && ++gameMissing >= 2 && !exiting) {
            gameSeen = false
            onGameExited()
        }
    }

    private var gameSeen = false
    private var gameMissing = 0

    @Volatile
    private var exiting = false

    /** Port of the ok-script window monitor: the game closed (hwnd lost). */
    private fun onGameExited() {
        val basic = runCatching { globalConfig.get(WWGame.BASIC_OPTION) }.getOrNull()
        if (basic?.get(WWGame.EXIT_WHEN_GAME_EXITS) == true) {
            Log.i(tag, "Auto exit because game exited")
            executor.pause()
            exiting = true
            notify("Auto exit because game exited", "", false)
            emit("exit", buildJsonObject { put("reason", "game exited") })
            scheduler.schedule({ shutdown() }, 500, TimeUnit.MILLISECONDS)
        } else {
            notify("Game Exited", "", false)
        }
    }

    private fun basicOption(key: String): Any? = runCatching { globalConfig.get(WWGame.BASIC_OPTION)[key] }.getOrNull()


    /** Basic Options › Trigger Interval (ms slept after each trigger pass, ok-script trigger_sleep). */
    private fun applyBasicOptions() {
        val basic = runCatching { globalConfig.get(WWGame.BASIC_OPTION) }.getOrNull() ?: return
        executor.triggerIntervalMs = ((basic.get(WWGame.TRIGGER_INTERVAL) as? Number)?.toLong() ?: 1L).coerceIn(0L, 60_000L)
        blur.refresh()
    }

    // ------------------------------------------------------------------ state json

    private fun taskId(t: BaseTask) = t.taskId

    private fun configTypeJson(m: Map<String, ConfigType>) = buildJsonObject {
        for ((k, v) in m) put(k, buildJsonObject {
            put("type", v.type)
            if (v.options.isNotEmpty()) put("options", JsonArray(v.options.map { JsonPrimitive(it) }))
            v.min?.let { put("min", it) }
            v.max?.let { put("max", it) }
            if (v.subConfigs.isNotEmpty()) put("subConfigs", buildJsonObject {
                for ((value, keys) in v.subConfigs) put(value, JsonArray(keys.map { JsonPrimitive(it) }))
            })
        })
    }

    private fun taskJson(t: BaseTask): JsonObject = buildJsonObject {
        put("id", taskId(t))
        put("name", t.displayName)
        put("description", t.description)
        put("group", t.groupName?.let { JsonPrimitive(it) } ?: JsonNull)
        put("icon", t.icon?.let { JsonPrimitive(it) } ?: JsonNull)
        put("type", if (t.isTrigger) "trigger" else "onetime")
        put("schedulable", t.supportScheduleTask)
        put("enabled", t.enabled)
        put("status", t.status())
        put("info", Config.toJsonElement(synchronized(t.info) { LinkedHashMap(t.info) }))
        put("config", t.config.toJson())
        put("configDefaults", Config.toJsonElement(t.config.defaults))
        put("configDescription", Config.toJsonElement(t.configDescription))
        put("configType", configTypeJson(t.configType))
    }

    fun stateJson(): JsonObject = buildJsonObject {
        put("version", platform.versionName)
        put("paused", executor.paused)
        put("currentTask", executor.currentTask?.let { JsonPrimitive(taskId(it)) } ?: JsonNull)
        put("uptimeMs", System.currentTimeMillis() - startTime)
        put("capture", buildJsonObject {
            put("width", executor.frameWidth)
            put("height", executor.frameHeight)
            put("display", "${touch.displayWidth}x${touch.displayHeight}")
            for ((k, v) in platform.captureInfo()) put(k, Config.toJsonElement(v))
        })
        put("game", buildJsonObject {
            put("package", gamePackage)
            put("inFront", gameInFrontCached())
        })
        put("tasks", buildJsonArray {
            for (t in executor.onetimeTasks) if (t.visible) add(taskJson(t))
            for (t in executor.triggerTasks) if (t.visible) add(taskJson(t))
        })
        put("globalConfigs", buildJsonArray {
            for ((opt, cfg) in globalConfig.all()) add(buildJsonObject {
                put("name", opt.name)
                put("description", opt.description)
                put("config", cfg.toJson())
                put("configDefaults", Config.toJsonElement(cfg.defaults))
                put("configDescription", Config.toJsonElement(opt.configDescription))
                put("configType", configTypeJson(opt.configType))
            })
        })
    }

    private fun logJson(r: LogRecord) = buildJsonObject {
        put("time", r.time); put("level", r.level.name); put("tag", r.tag); put("message", r.message)
    }

    fun helloJson() = buildJsonObject {
        put("version", platform.versionName)
        put("versionCode", platform.versionCode)
        put("pid", platform.pid)
        put("apk", platform.apkPath)
        put("apkMtime", platform.apkMtime)
    }

    // ------------------------------------------------------------------ commands

    private fun JsonObject.str(k: String) = (this[k] as? JsonPrimitive)?.content
    private fun JsonObject.int(k: String, def: Int) = (this[k] as? JsonPrimitive)?.intOrNull ?: def
    private fun JsonObject.dbl(k: String, def: Double) = (this[k] as? JsonPrimitive)?.doubleOrNull ?: def
    private fun JsonObject.bool(k: String) = (this[k] as? JsonPrimitive)?.booleanOrNull

    private fun task(args: JsonObject): BaseTask {
        val id = args.str("task") ?: throw IllegalArgumentException("missing task")
        return executor.allTasks().firstOrNull { taskId(it) == id || it.name == id || it.displayName == id } ?: throw IllegalArgumentException("unknown task $id")
    }

    private val ok: JsonElement = JsonObject(emptyMap())

    /**
     * The connection whose floating panel paused the engine (`pause` with `auto`), -1 when none. The pause belongs to
     * that panel: when its connection closes (the app crashed or was killed with the panel open) the engine resumes,
     * instead of staying paused mid-task with nobody left to resume it.
     */
    private val autoPauseClient = java.util.concurrent.atomic.AtomicLong(-1)

    /** IpcServer: [clientId]'s connection closed. */
    fun onClientClosed(clientId: Long) {
        if (clientId < 0 || !autoPauseClient.compareAndSet(clientId, -1)) return
        if (executor.paused) {
            Log.i(tag, "the app that paused the engine for its floating panel disconnected, resuming")
            executor.start()
        }
    }

    fun handle(cmd: String, args: JsonObject, clientId: Long = -1): JsonElement = when (cmd) {
        "ping" -> buildJsonObject { put("time", System.currentTimeMillis()) }
        "getState" -> stateJson()
        "startTask" -> {
            val t = task(args)
            if (t.isTrigger) throw IllegalArgumentException("${taskId(t)} is a trigger task")
            // `-e` of a scheduled start: exit the game and the app once this task is done
            if (args.bool("exitAfter") == true) t.exitAfterTask = true
            t.start()
            onTaskStateChanged(); ok
        }
        "stopTask" -> {
            if (args["task"] != null) {
                // one task: cancel it in the queue, or stop it when it is the running one
                val t = task(args)
                if (executor.currentTask === t) executor.stopCurrentTask() else if (!t.isTrigger) t.disable()
            } else {
                for (t in executor.onetimeTasks) if (t.enabled && t !== executor.currentTask) t.disable()
                if (executor.currentTask?.isTrigger != true) executor.stopCurrentTask()
            }
            onTaskStateChanged(); ok
        }
        "setTriggerEnabled" -> {
            val t = task(args).takeIf { it.isTrigger } ?: throw IllegalArgumentException("not a trigger task")
            if (args.bool("enabled") == true) {
                t.enable(); executor.start()
            } else {
                t.disable()
                if (executor.currentTask === t) executor.stopCurrentTask()
            }
            onTaskStateChanged(); ok
        }
        "pause" -> {
            // auto: the floating panel's pause, released when its connection closes; any other pause stays
            autoPauseClient.set(if (args.bool("auto") == true) clientId else -1)
            executor.pause(); interaction.releaseAll(); ok
        }
        "resume" -> {
            autoPauseClient.set(-1)
            executor.start(); ok
        }
        "setConfig" -> {
            val t = task(args)
            val key = args.str("key") ?: throw IllegalArgumentException("missing key")
            val err = t.config.trySet(key, Config.jsonToAny(args["value"] ?: JsonNull))
            onTaskStateChanged()
            buildJsonObject { put("error", err?.let { JsonPrimitive(it) } ?: JsonNull) }
        }
        "setGlobalConfig" -> {
            val name = args.str("option") ?: throw IllegalArgumentException("missing option")
            val key = args.str("key") ?: throw IllegalArgumentException("missing key")
            val cfg = globalConfig.get(name)
            val err = cfg.trySet(key, Config.jsonToAny(args["value"] ?: JsonNull))
            WWGame.applyLayout(globalConfig, interaction, featureSet, landscapeDisplayWidth())
            applyBasicOptions()
            onTaskStateChanged()
            buildJsonObject { put("error", err?.let { JsonPrimitive(it) } ?: JsonNull) }
        }
        "resetConfig" -> {
            task(args).config.resetToDefaults(); onTaskStateChanged(); ok
        }
        "screenshot" -> screenshotJson(args.int("maxWidth", 960), args.int("quality", 70))
        "getLogs" -> {
            val limit = args.int("limit", 300)
            val list = synchronized(logRing) { logRing.toList().takeLast(limit) }
            buildJsonObject { put("logs", JsonArray(list.map { logJson(it) })) }
        }
        "launchGame" -> {
            if (platform.appPid(gamePackage) == null) com.okww.engine.ww.WWGlobals.markGameStarting()
            platform.launchApp(gamePackage); ok
        }
        "shutdown" -> {
            Log.i(tag, "shutdown requested")
            scheduler.schedule({ shutdown() }, 100, TimeUnit.MILLISECONDS)
            ok
        }
        else -> if (cmd.startsWith("debug.")) debugCommand(cmd.removePrefix("debug."), args)
        else if (cmd.startsWith("scripts.")) scriptsCommand(cmd.removePrefix("scripts."), args)
        else if (cmd.startsWith("templates.")) templates.handle(cmd.removePrefix("templates."), args)
        else if (cmd.startsWith("diagnosis.")) diagnosis.handle(cmd.removePrefix("diagnosis."), args)
        else throw IllegalArgumentException("unknown command $cmd")
    }

    private fun compileErrorJson(e: CompileError) = buildJsonObject {
        put("error", e.toString()); put("message", e.message); put("line", e.line); put("column", e.column)
    }

    /** Custom script tasks: the app's Script page (port of ok-script's EditTaskTab). */
    private fun scriptsCommand(cmd: String, args: JsonObject): JsonElement = when (cmd) {
        "list" -> buildJsonObject {
            put("dir", scripts.dir.path)
            put("scripts", JsonArray(scripts.list().map { e ->
                buildJsonObject {
                    put("file", e.file); put("taskId", e.taskId); put("name", e.name); put("description", e.description)
                    put("error", e.error?.let { JsonPrimitive(it.toString()) } ?: JsonNull)
                    put("errorLine", e.error?.line ?: 0)
                }
            }))
        }
        "get" -> {
            val file = args.str("file") ?: throw IllegalArgumentException("missing file")
            buildJsonObject { put("file", ScriptSource.validateFileName(file)); put("source", scripts.read(file)) }
        }
        "save" -> {
            val file = args.str("file") ?: throw IllegalArgumentException("missing file")
            val source = args.str("source") ?: throw IllegalArgumentException("missing source")
            when (val r = scripts.save(file, source, create = args.bool("create") == true)) {
                is ScriptManager.SaveResult.Saved -> buildJsonObject { put("file", r.file); put("taskId", r.taskId) }
                is ScriptManager.SaveResult.Invalid -> compileErrorJson(r.error)
            }
        }
        "delete" -> {
            scripts.delete(args.str("file") ?: throw IllegalArgumentException("missing file")); ok
        }
        "reload" -> {
            scripts.reload(); ok
        }
        "templates" -> buildJsonObject {
            put("categories", JsonArray(ScriptLibrary.CATEGORIES.map { JsonPrimitive(it) }))
            put("templates", JsonArray(ScriptLibrary.SNIPPETS.map { s ->
                buildJsonObject { put("category", s.category); put("title", s.title); put("code", s.code) }
            }))
            put("guide", ScriptLibrary.GUIDE)
        }
        "record.start" -> {
            val dev = recorder.start()
            buildJsonObject { put("device", dev.path); put("name", dev.name); put("rotation", touch.displayRotation) }
        }
        "record.stop" -> {
            val (code, count) = recorder.stop(RecordLoop.of(args.str("loop")), args.int("times", 1))
            buildJsonObject { put("code", code); put("gestures", count) }
        }
        "record.cancel" -> {
            recorder.cancel(); ok
        }
        "record.status" -> buildJsonObject { put("recording", recorder.recording) }
        else -> throw IllegalArgumentException("unknown command scripts.$cmd")
    }

    /** Port of ok-script's exit after task: `stop_hwnd()` (close the game), wait, then quit the app and the engine. */
    override fun exitGameAndApp() {
        exiting = true
        Log.i(tag, "closing the game $gamePackage")
        platform.forceStopApp(gamePackage)
        Thread.sleep(5000)
        // the app stops its service and does not reconnect; then the engine exits
        emit("exit", buildJsonObject { put("reason", "exit after task") })
        scheduler.schedule({ shutdown() }, 500, TimeUnit.MILLISECONDS)
    }

    fun shutdown() {
        try {
            executor.stop()
            interaction.releaseAll()
        } catch (_: Throwable) {
        }
        try {
            capture.close()
        } catch (_: Throwable) {
        }
        platform.exit()
    }

    private fun latestFrame(): Mat? = capture.nextFrame(0, 1500)

    private fun screenshotJson(maxWidth: Int, quality: Int): JsonElement {
        val f = latestFrame() ?: throw IllegalStateException("no frame")
        try {
            val scaled = if (f.cols() > maxWidth) ImageUtil.resize(f, maxWidth, (f.rows() * maxWidth.toDouble() / f.cols()).toInt(), Imgproc.INTER_AREA) else f
            val bytes = ImageUtil.encodeJpeg(scaled, quality)
            return buildJsonObject {
                put("jpeg", Base64.getEncoder().encodeToString(bytes))
                put("width", scaled.cols()); put("height", scaled.rows())
            }
        } finally {
            f.release()
        }
    }

    private fun boxesJson(boxes: List<Box>) = JsonArray(boxes.map {
        buildJsonObject {
            put("name", it.name?.let { n -> JsonPrimitive(n) } ?: JsonNull)
            put("x", it.x); put("y", it.y); put("width", it.width); put("height", it.height)
            put("confidence", it.confidence)
        }
    })

    private val debugLock = Any()

    private fun debugCommand(cmd: String, args: JsonObject): JsonElement = synchronized(debugLock) {
        when (cmd) {
            "tap" -> {
                val x = args.dbl("x", 0.0).toFloat(); val y = args.dbl("y", 0.0).toFloat()
                interaction.debugTap(x, y, args.int("ms", 60)); ok
            }
            "swipe" -> {
                interaction.debugSwipe(
                    args.dbl("x1", 0.0).toFloat(), args.dbl("y1", 0.0).toFloat(),
                    args.dbl("x2", 0.0).toFloat(), args.dbl("y2", 0.0).toFloat(), args.int("ms", 300)
                ); ok
            }
            "key" -> {
                val key = args.str("key") ?: throw IllegalArgumentException("missing key")
                when (args.str("action") ?: "press") {
                    "down" -> interaction.sendKeyDown(key)
                    "up" -> interaction.sendKeyUp(key)
                    else -> interaction.sendKey(key, args.dbl("downTime", 0.05))
                }
                ok
            }
            "releaseAll" -> {
                interaction.releaseAll(); ok
            }
            "frame" -> {
                val f = latestFrame() ?: throw IllegalStateException("no frame")
                try {
                    buildJsonObject {
                        put("png", Base64.getEncoder().encodeToString(ImageUtil.encodePng(f)))
                        put("width", f.cols()); put("height", f.rows())
                    }
                } finally {
                    f.release()
                }
            }
            "saveFrame" -> {
                val path = args.str("path") ?: File(dataDir, "frames/frame_${System.currentTimeMillis()}.png").path
                val f = latestFrame() ?: throw IllegalStateException("no frame")
                try {
                    ImageUtil.write(File(path), f)
                } finally {
                    f.release()
                }
                buildJsonObject { put("path", path) }
            }
            "find" -> {
                val f = latestFrame() ?: throw IllegalStateException("no frame")
                try {
                    featureSet.checkSize(f)
                    val names = (args.str("feature") ?: throw IllegalArgumentException("feature is required"))
                        .split(',').map { it.trim() }
                    val box = (args["box"] as? JsonArray)?.map { it.jsonPrimitive.content.toDouble().toInt() }
                        ?.let { Box(it[0], it[1], it[2], it[3]) }
                    val res = featureSet.findFeature(
                        f, names, threshold = args.dbl("threshold", 0.0), box = box,
                        horizontalVariance = args.dbl("hv", 0.0), verticalVariance = args.dbl("vv", 0.0),
                        useGrayScale = args.bool("gray") == true,
                    )
                    buildJsonObject { put("boxes", boxesJson(res)) }
                } finally {
                    f.release()
                }
            }
            "ocr" -> {
                val f = latestFrame() ?: throw IllegalStateException("no frame")
                try {
                    val ocr = executor.ocr ?: throw IllegalStateException("OCR unavailable")
                    val x = args.dbl("x", 0.0); val y = args.dbl("y", 0.0)
                    val tx = args.dbl("toX", 1.0); val ty = args.dbl("toY", 1.0)
                    val b = com.okww.engine.core.relativeBox(f.cols(), f.rows(), x, y, tx, ty)
                    val crop = ImageUtil.crop(f, b)
                    val t0 = System.nanoTime()
                    val lines = ocr.ocr(crop)
                    val ms = (System.nanoTime() - t0) / 1_000_000
                    buildJsonObject {
                        put("ms", ms)
                        put("boxes", boxesJson(lines.map { Box(it.x + b.x, it.y + b.y, it.width, it.height, it.confidence, it.text) }))
                    }
                } finally {
                    f.release()
                }
            }
            "yolo" -> {
                val f = latestFrame() ?: throw IllegalStateException("no frame")
                try {
                    val d = executor.detector ?: throw IllegalStateException("detector unavailable")
                    buildJsonObject { put("boxes", boxesJson(d.detect(f, args.dbl("threshold", 0.3)))) }
                } finally {
                    f.release()
                }
            }
            "reloadTemplates" -> {
                featureSet.reload(); ok
            }
            "memprof" -> {
                executor.memProfile = args.bool("on") ?: !executor.memProfile
                buildJsonObject { put("memprof", executor.memProfile) }
            }
            "eval" -> {
                // run a named debug probe defined by the game module (e.g. "in_team", "in_combat")
                val name = args.str("name") ?: throw IllegalArgumentException("missing name")
                val r = WWGame.debugProbe(this, name, args)
                Config.toJsonElement(r)
            }
            "hud" -> Config.toJsonElement(interaction.describe())
            else -> throw IllegalArgumentException("unknown debug command $cmd")
        }
    }
}
