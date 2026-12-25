package com.okww.android.service

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.util.Log
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import com.okww.android.App
import android.app.KeyguardManager
import com.okww.android.engine.ConnectionStatus
import com.okww.android.engine.EngineNotification
import com.okww.android.engine.EnginePhase
import com.okww.android.engine.EngineState
import com.okww.android.engine.TaskMatcher
import com.okww.android.engine.RootShell
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonPrimitive
import com.okww.android.engine.displayString
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/**
 * Foreground service: keeps the engine connection alive in the background, shows the status
 * notification, forwards engine `notify` events as notifications and hosts the floating overlay.
 */
class EngineService : LifecycleService() {
    private val app get() = application as App
    private var overlay: OverlayController? = null
    private var blurOverlay: BlurOverlay? = null

    override fun onCreate() {
        super.onCreate()
        startInForeground()
        app.client.connect(app.settings.token.value, app.settings.port.value)
        observe()
    }

    private fun startInForeground() {
        val n = Notifications.status(this, app.client.status.value, app.client.state.value, null)
        try {
            val type = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
            ServiceCompat.startForeground(this, Notifications.ID_STATUS, n, type)
        } catch (e: Exception) {
            Log.e(TAG, "startForeground failed", e)
            stopSelf()
        }
    }

    @OptIn(FlowPreview::class)
    private fun observe() {
        val client = app.client
        val nm = getSystemService(NotificationManager::class.java)

        // Status notification, rate limited to ~1 update/s (info events can be frequent).
        lifecycleScope.launch {
            combine(client.status, client.state, client.taskInfo, client.engineStopped) { status, state, info, stopped ->
                val log = state?.currentTask?.let { info[it]?.get("Log")?.displayString() }
                StatusNote(status, state, log, stopped)
            }.distinctUntilChanged().collect { (status, state, log, stopped) ->
                nm.notify(Notifications.ID_STATUS, Notifications.status(this@EngineService, status, state, log, stopped))
                delay(1_000)
            }
        }

        lifecycleScope.launch {
            client.notifications.collect { if (systemNotifications()) Notifications.postEvent(this@EngineService, it) }
        }

        // "Exit After Task": the engine closed the game and exits; the app stops its service and overlay (ok-script quits).
        lifecycleScope.launch {
            client.exitRequests.collect {
                Log.i(TAG, "engine exit after task, stopping")
                app.controller.detach()
            }
        }

        // Remember Basic Options › Auto Start Game When App Starts for the next app start (the engine may be down then).
        lifecycleScope.launch {
            client.state.collect { st ->
                val v = st?.globalConfigs?.firstOrNull { it.name == "Basic Options" }
                    ?.config?.get("Auto Start Game When App Starts")?.jsonPrimitive?.booleanOrNull
                if (v != null && v != app.settings.autoStartGame.value) app.settings.autoStartGame.value = v
            }
        }

        // Keep the display on while a one-time task runs, like ok-script's prevent_sleeping() around task.run()
        // (SetThreadExecutionState ES_CONTINUOUS|ES_DISPLAY_REQUIRED): the game pauses when the screen turns off.
        lifecycleScope.launch {
            combine(client.status, client.state) { status, state ->
                status == ConnectionStatus.Connected && state != null && !state.paused &&
                    state.currentTask?.let { id -> state.task(id)?.isTrigger == false } == true
            }.distinctUntilChanged().collect { running -> setKeepScreenOn(running) }
        }

        // Blur patches over the game UID (Basic Options › Enable Blur); never over this app.
        lifecycleScope.launch {
            combine(client.blur, app.inForeground) { blur, inApp -> blur.takeUnless { inApp } }.collect { blur ->
                if (blur == null || blur.patches.isEmpty() || !Settings.canDrawOverlays(this@EngineService)) blurOverlay?.clear()
                else (blurOverlay ?: BlurOverlay(this@EngineService).also { blurOverlay = it }).show(blur)
            }
        }

        // Overlay visibility.
        lifecycleScope.launch {
            combine(
                app.settings.overlayEnabled.state,
                app.settings.overlayHideInApp.state,
                app.inForeground,
                client.status,
            ) { enabled, hideInApp, inApp, status ->
                enabled && !(hideInApp && inApp) && status != ConnectionStatus.Idle
            }.distinctUntilChanged().collect { show -> setOverlayVisible(show) }
        }
    }

    private var screenLock: PowerManager.WakeLock? = null

    /**
     * Turns the screen on (root) and dismisses a keyguard that has no PIN/pattern. Some devices (OnePlus on
     * Android 16+) ignore an injected WAKEUP key while dozing; POWER wakes them, but only sent while the screen is
     * off since it would turn a lit screen off.
     */
    private suspend fun wakeScreen() = withContext(Dispatchers.IO) {
        val pm = getSystemService(PowerManager::class.java)
        runCatching {
            if (!pm.isInteractive) {
                RootShell.run("input keyevent KEYCODE_WAKEUP", timeoutSec = 5)
                delay(1_000)
                if (!pm.isInteractive) {
                    Log.i(TAG, "WAKEUP ignored, sending POWER")
                    RootShell.run("input keyevent KEYCODE_POWER", timeoutSec = 5)
                    delay(1_000)
                }
            }
            RootShell.run("wm dismiss-keyguard", timeoutSec = 5)
        }.onFailure { Log.w(TAG, "could not wake the screen", it) }
    }

    @Suppress("DEPRECATION") // SCREEN_BRIGHT_WAKE_LOCK: a service has no window for FLAG_KEEP_SCREEN_ON
    private fun setKeepScreenOn(on: Boolean) {
        if (on) {
            if (screenLock?.isHeld == true) return
            screenLock = getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.SCREEN_BRIGHT_WAKE_LOCK, "okww:task")
                .apply { setReferenceCounted(false); acquire() }
            Log.i(TAG, "task running: keeping the screen on")
        } else {
            screenLock?.let { if (it.isHeld) it.release() }
            screenLock = null
        }
    }

    /** The engine's Notification › System Notification option (ok-script shows tray notifications only when on). */
    private fun systemNotifications(): Boolean =
        app.client.state.value?.globalConfigs?.firstOrNull { it.name == "Notification" }
            ?.config?.get("System Notification")?.jsonPrimitive?.booleanOrNull ?: true

    private fun setOverlayVisible(show: Boolean) {
        if (show && Settings.canDrawOverlays(this)) {
            if (overlay == null) {
                overlay = OverlayController(this, app.client, app.settings, lifecycleScope).also { it.show() }
            }
        } else {
            overlay?.hide()
            overlay = null
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        val client = app.client
        when (intent?.action) {
            ACTION_STOP_TASK -> lifecycleScope.launch { client.stopTask() }
            ACTION_PAUSE -> lifecycleScope.launch { client.pause() }
            ACTION_RESUME -> lifecycleScope.launch { client.resume() }
            ACTION_RUN_SCHEDULE -> intent.getStringExtra(EXTRA_SCHEDULE_ID)?.let { id ->
                lifecycleScope.launch { runSchedule(id) }
            }
            ACTION_RUN_TASK -> {
                val query = intent.getStringExtra(EXTRA_TASK).orEmpty()
                val exit = intent.getBooleanExtra(EXTRA_EXIT, false) ||
                    intent.getStringExtra(EXTRA_EXIT)?.lowercase() in setOf("true", "1", "yes")
                lifecycleScope.launch { runTaskCommand(query, exit) }
            }
            ACTION_DISCONNECT -> {
                app.controller.detach()
                return START_NOT_STICKY
            }
            ACTION_REFRESH_OVERLAY -> {
                overlay?.hide()
                overlay = null
                setOverlayVisible(
                    app.settings.overlayEnabled.value && client.status.value != ConnectionStatus.Idle &&
                        !(app.settings.overlayHideInApp.value && app.inForeground.value)
                )
            }
        }
        return START_STICKY
    }

    /** One scheduled run (the alarm of a schedule; ok-script `-t N [-e]` from the Windows Task Scheduler). */
    private suspend fun runSchedule(id: String) {
        val s = app.schedules.get(id) ?: return
        runTask("Schedule: ${com.okww.android.ui.cleanTaskName(s.taskName)}", "scheduled", s.autoExit, s.timeoutHours) { s.taskId }
    }

    /**
     * ok-script's command line (`-t <task> [-e]`, README "命令行参数") for rooted Android: started with
     * `su -c 'am start-foreground-service -n com.okww.android/.service.EngineService -a com.okww.android.RUN_TASK
     * --es task <task> [--ez exit true]'`. The service is not exported, so only root (or the system) can send it.
     */
    private suspend fun runTaskCommand(query: String, exitAfter: Boolean) {
        Log.i(TAG, "run task command: \"$query\" (exit=$exitAfter)")
        runTask("Run task: $query", "command", exitAfter, timeoutHours = 0) { state ->
            when (val r = TaskMatcher.find(state.tasks, query)) {
                is TaskMatcher.Result.Found -> r.task.id
                is TaskMatcher.Result.Error -> throw IllegalArgumentException(r.message)
            }
        }
    }

    /**
     * A task run started from outside the app: start the engine if needed, wake the screen, start the task (queued
     * if another one runs) and stop it when [timeoutHours] (> 0) is reached. [taskId] picks the task from the
     * engine's task list (throws IllegalArgumentException with a message for the notification).
     */
    private suspend fun runTask(
        title: String,
        source: String,
        exitAfter: Boolean,
        timeoutHours: Int,
        taskId: (EngineState) -> String,
    ) {
        val client = app.client
        fun post(message: String, error: Boolean = false) =
            Notifications.postEvent(this, EngineNotification(title, message, error))
        if (!app.controller.startAndWait()) {
            val phase = app.controller.phase.value
            post("The engine did not start" + if (phase is EnginePhase.Failed) ": ${phase.message}" else "", error = true)
            return
        }
        val state = withTimeoutOrNull(10_000) { client.state.first { it != null && it.tasks.isNotEmpty() } }
        if (state == null) {
            post("The engine did not send its task list", error = true)
            return
        }
        val id = try {
            taskId(state)
        } catch (e: IllegalArgumentException) {
            Log.w(TAG, "$source run: ${e.message}")
            post(e.message ?: "Task not found", error = true)
            return
        }
        // the game only runs on a lit screen: wake it and dismiss a keyguard without a PIN/pattern
        wakeScreen()
        val st = client.state.value
        if (st?.currentTask == id || st?.task(id)?.enabled == true) {
            Log.i(TAG, "$source $id is already running, ignored")
            return
        }
        client.startTask(id, exitAfter = exitAfter)?.let { err ->
            post("Could not start: $err", error = true)
            return
        }
        Log.i(TAG, "$source $id started (exitAfter=$exitAfter, timeout=$timeoutHours h)")
        delay(4_000)
        if (getSystemService(KeyguardManager::class.java).isKeyguardLocked) {
            post("Unlock the phone so the game can come to the front. The task waits until then.")
        }
        if (timeoutHours > 0) {
            delay(timeoutHours * 3_600_000L)
            val now = client.state.value
            if (now?.currentTask == id || now?.task(id)?.enabled == true) {
                Log.i(TAG, "$source $id reached its time limit, stopping")
                client.stopTask()
                post("Stopped after the time limit of $timeoutHours h")
            }
        }
    }

    override fun onDestroy() {
        setKeepScreenOn(false)
        blurOverlay?.clear()
        blurOverlay = null
        overlay?.hide()
        overlay = null
        super.onDestroy()
    }

    companion object {
        private const val TAG = "EngineService"
        const val ACTION_STOP_TASK = "com.okww.android.STOP_TASK"
        const val ACTION_PAUSE = "com.okww.android.PAUSE"
        const val ACTION_RESUME = "com.okww.android.RESUME"
        const val ACTION_DISCONNECT = "com.okww.android.DISCONNECT"
        const val ACTION_REFRESH_OVERLAY = "com.okww.android.REFRESH_OVERLAY"
        const val ACTION_RUN_SCHEDULE = "com.okww.android.RUN_SCHEDULE"
        const val EXTRA_SCHEDULE_ID = "schedule"
        /** Run a task by number, class name or name (see [TaskMatcher]); `exit` = exit the game and engine after. */
        const val ACTION_RUN_TASK = "com.okww.android.RUN_TASK"
        const val EXTRA_TASK = "task"
        const val EXTRA_EXIT = "exit"

        /** Starts a scheduled run (from the alarm receiver). */
        fun runSchedule(context: Context, scheduleId: String) {
            try {
                ContextCompat.startForegroundService(
                    context,
                    Intent(context, EngineService::class.java).setAction(ACTION_RUN_SCHEDULE).putExtra(EXTRA_SCHEDULE_ID, scheduleId),
                )
            } catch (e: Exception) {
                Log.e(TAG, "could not start the scheduled run", e)
            }
        }

        fun start(context: Context, action: String? = null) {
            try {
                ContextCompat.startForegroundService(
                    context, Intent(context, EngineService::class.java).setAction(action)
                )
            } catch (e: Exception) {
                Log.w(TAG, "could not start service", e)
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, EngineService::class.java))
        }
    }
}

/** What the status notification shows. */
private data class StatusNote(val status: ConnectionStatus, val state: EngineState?, val log: String?, val engineStopped: Boolean)
