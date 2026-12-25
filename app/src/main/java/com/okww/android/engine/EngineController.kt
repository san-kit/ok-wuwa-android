package com.okww.android.engine

import android.content.Context
import android.util.Log
import com.okww.android.AppSettings
import com.okww.android.engine.RootShell.RootStatus
import com.okww.android.service.EngineService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File

/** What the controller is doing right now (shown on the Home screen). */
sealed interface EnginePhase {
    data object Idle : EnginePhase
    data class Working(val message: String) : EnginePhase
    data class Failed(val message: String, val engineOut: String? = null) : EnginePhase
}

/**
 * Engine lifecycle: root check, launching the engine through `su`, version check, attach/stop,
 * and the root permission helper. All `su` calls happen only on explicit user actions.
 */
class EngineController(
    private val context: Context,
    private val settings: AppSettings,
    val client: EngineClient,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Mutex()

    private val _root = MutableStateFlow<RootStatus>(RootStatus.Unknown)
    val root: StateFlow<RootStatus> = _root.asStateFlow()

    private val _phase = MutableStateFlow<EnginePhase>(EnginePhase.Idle)
    val phase: StateFlow<EnginePhase> = _phase.asStateFlow()

    /** Set when the connected engine was started from a different APK build. */
    private val _versionMismatch = MutableStateFlow(false)
    val versionMismatch: StateFlow<Boolean> = _versionMismatch.asStateFlow()

    val suPresent: Boolean by lazy { RootShell.suBinaryPresent() }

    private val port: Int get() = settings.port.value

    private val apkPath: String get() = context.applicationInfo.sourceDir
    private val nativeLibDir: String get() = context.applicationInfo.nativeLibraryDir
    private val apkMtime: Long get() = File(apkPath).lastModified()

    @Volatile
    private var staleRestartTried = false

    init {
        scope.launch {
            client.hello.collectLatest { h ->
                if (h == null) return@collectLatest
                val mismatch = !matchesApk(h)
                _versionMismatch.value = mismatch
                // own coroutine: the new engine's hello must not cancel the restart half-way
                if (mismatch && !staleRestartTried) scope.launch { restartStaleEngine() }
            }
        }
    }

    /**
     * The engine we reconnected to was started from another build of the app (the app was updated while it ran, and
     * the service reattached on its own). Restart it with this build, unless a one-time task is running: then the
     * Home page keeps showing the "different build" banner. Once per app process.
     */
    private suspend fun restartStaleEngine() {
        if (staleRestartTried) return
        staleRestartTried = true
        val st = withTimeoutOrNull(5_000) { client.state.first { it != null } }
        // currentTask is also the trigger being checked; only a one-time task keeps the old engine
        val oneTime = st?.currentTask?.let { st.task(it) }?.takeIf { !it.isTrigger }
        if (st == null || oneTime != null) {
            Log.i(TAG, "engine is from another app build but ${if (st == null) "sent no state" else "runs ${oneTime?.id}"}, not restarting")
            return
        }
        Log.i(TAG, "engine is from another app build, restarting it")
        lock.withLock { doStart(forceRestart = false) }
    }

    private fun matchesApk(h: Hello) = h.apk == apkPath && h.apkMtime == apkMtime

    fun checkRoot() {
        scope.launch { ensureRoot() }
    }

    private suspend fun ensureRoot(): Boolean {
        if (_root.value == RootStatus.Granted) return true
        _root.value = RootStatus.Checking
        val r = RootShell.check()
        _root.value = r
        return r == RootStatus.Granted
    }

    /**
     * Connects to a running engine if one answers with our token (no root needed). Used on app start.
     */
    fun attachIfRunning() {
        scope.launch {
            if (client.status.value != ConnectionStatus.Idle) return@launch
            val hello = EngineClient.probe(settings.token.value, port) ?: return@launch
            Log.i(TAG, "engine already running: pid=${hello.pid}")
            attach()
        }
    }

    /** Connect to an engine (already running or just launched), and start the foreground service. */
    private fun attach() {
        client.connect(settings.token.value, port)
        settings.engineWanted.value = true
        EngineService.start(context)
    }

    /** Start (or attach to) the engine. */
    fun start() {
        scope.launch { lock.withLock { doStart(forceRestart = false) } }
    }

    private var autoStarted = false

    /**
     * Basic Options › Auto Start Game When App Starts (ok-script calls start_controller.start() on launch): start the
     * engine and the game, once per app process.
     */
    fun autoStartGame() {
        if (autoStarted) return attachIfRunning()
        autoStarted = true
        scope.launch {
            if (!startAndWait()) return@launch
            Log.i(TAG, "Auto Start Game When App Starts")
            runCatching { client.request("launchGame") }.onFailure { Log.w(TAG, "auto start game failed", it) }
        }
    }

    /** Starts (or attaches to) the engine and waits for the connection. Used by scheduled runs. */
    suspend fun startAndWait(): Boolean {
        lock.withLock { doStart(forceRestart = false) }
        return client.awaitConnected(15_000)
    }

    fun restart() {
        scope.launch { lock.withLock { doStart(forceRestart = true) } }
    }

    private suspend fun doStart(forceRestart: Boolean) {
        val token = settings.token.value
        _phase.value = EnginePhase.Working("Looking for a running engine…")
        var existing = EngineClient.probe(token, port)
        // A busy engine can answer late. Ask again with more time before taking it for one started with another
        // token: that branch kills it, and a healthy engine in the middle of a task would be lost.
        if (existing == null && EngineClient.portOpen(port)) existing = EngineClient.probe(token, port, timeoutMs = 6_000)
        if (existing != null) {
            if (!forceRestart && matchesApk(existing)) {
                attach()
                awaitConnection()
                return
            }
            _phase.value = EnginePhase.Working(
                if (forceRestart) "Stopping the engine…" else "Engine is from an older app build, restarting…"
            )
            client.disconnect()
            EngineClient.probe(token, port, shutdown = true)
            if (!waitPortClosed(10_000)) {
                _phase.value = EnginePhase.Failed("The old engine did not exit (port $port still open).")
                return
            }
        } else if (EngineClient.portOpen(port)) {
            // Something listens but rejects our token: an engine started with another token (an earlier install of
            // the app, or the token was changed in Settings › Advanced). Only processes named okww_engine are killed.
            _phase.value = EnginePhase.Working("Stopping an engine started with another token…")
            if (ensureRoot()) runCatching { RootShell.run("pkill -f okww_engine") }
            if (!waitPortClosed(5_000)) {
                _phase.value = EnginePhase.Failed("Port $port is used by another program, the engine cannot start.")
                return
            }
        }

        _phase.value = EnginePhase.Working("Requesting root access…")
        if (!ensureRoot()) {
            _phase.value = EnginePhase.Failed(
                when (val r = _root.value) {
                    RootStatus.NoSu -> "No su binary found. The engine needs root (Magisk/KernelSU)."
                    is RootStatus.Denied -> "Root access was denied: ${r.detail}"
                    else -> "Root access is not available."
                }
            )
            return
        }

        _phase.value = EnginePhase.Working("Launching the engine…")
        val launch = runCatching { RootShell.run(launchCommand(token)) }.getOrElse {
            _phase.value = EnginePhase.Failed("Failed to run su: ${it.message}")
            return
        }
        if (!launch.ok) {
            _phase.value = EnginePhase.Failed("Launch command failed (${launch.exitCode}): ${launch.output}", readEngineOut())
            return
        }

        _phase.value = EnginePhase.Working("Waiting for the engine to start…")
        val deadline = System.currentTimeMillis() + 20_000
        var hello: Hello? = null
        while (System.currentTimeMillis() < deadline) {
            hello = EngineClient.probe(token, port)
            if (hello != null) break
            delay(500)
        }
        if (hello == null) {
            _phase.value = EnginePhase.Failed("The engine did not start within 20 s.", readEngineOut())
            return
        }
        attach()
        awaitConnection()
    }

    private suspend fun awaitConnection() {
        _phase.value = EnginePhase.Working("Connecting…")
        _phase.value = if (client.awaitConnected(10_000)) EnginePhase.Idle
        else EnginePhase.Failed("Could not connect to the engine: ${client.lastError.value ?: "timeout"}")
    }

    private suspend fun waitPortClosed(timeoutMs: Long): Boolean {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            if (!EngineClient.portOpen(port)) return true
            delay(300)
        }
        return false
    }

    private fun launchCommand(token: String): String {
        val q = RootShell::quote
        // OPENCV_THREAD_POOL_ACTIVE_WAIT_*: OpenCV's idle pool threads sleep instead of spinning (see ServerMain)
        return "mkdir -p $ENGINE_DATA_DIR && cd $ENGINE_DATA_DIR && " +
            "(OPENCV_THREAD_POOL_ACTIVE_WAIT_WORKER=0 OPENCV_THREAD_POOL_ACTIVE_WAIT_MAIN=0 " +
            "CLASSPATH=${q(apkPath)} setsid app_process -Djava.library.path=${q(nativeLibDir)} /system/bin " +
            "--nice-name=okww_engine com.okww.server.ServerMain --token ${q(token)} --port $port " +
            "--data $ENGINE_DATA_DIR --apk ${q(apkPath)} --libdir ${q(nativeLibDir)} " +
            "> $ENGINE_OUT 2>&1 < /dev/null &)"
    }

    /** Stops the engine (`shutdown`) and the foreground service. */
    fun stop() {
        scope.launch {
            lock.withLock {
                _phase.value = EnginePhase.Working("Stopping the engine…")
                settings.engineWanted.value = false
                if (client.isConnected) client.shutdown() else EngineClient.probe(settings.token.value, port, shutdown = true)
                client.disconnect()
                EngineService.stop(context)
                _phase.value = if (waitPortClosed(5_000)) EnginePhase.Idle
                else EnginePhase.Failed("The engine is still listening on port $port.")
            }
        }
    }

    /** Disconnects the app without stopping the engine. */
    fun detach() {
        settings.engineWanted.value = false
        client.disconnect()
        EngineService.stop(context)
        _phase.value = EnginePhase.Idle
    }

    fun clearError() {
        if (_phase.value is EnginePhase.Failed) _phase.value = EnginePhase.Idle
    }

    suspend fun readEngineOut(): String? = runCatching {
        RootShell.run("tail -n 60 $ENGINE_OUT 2>&1", timeoutSec = 10).output
    }.getOrNull()

    fun showEngineOut() {
        scope.launch {
            val out = readEngineOut() ?: "Could not read $ENGINE_OUT"
            _phase.value = EnginePhase.Failed("Last output of the engine:", out)
        }
    }

    /** One step of [grantPermissionsWithRoot]: what was granted, whether it worked, the command and its output. */
    data class GrantStep(val label: String, val ok: Boolean, val command: String, val output: String = "")

    /** Grants the app's special permissions using root. */
    suspend fun grantPermissionsWithRoot(): List<GrantStep> {
        if (!ensureRoot()) return listOf(GrantStep("Root access", false, "su", "Root access is not available."))
        val pkg = context.packageName
        val steps = listOf(
            "Overlay" to "appops set $pkg SYSTEM_ALERT_WINDOW allow",
            "Notifications" to "pm grant $pkg android.permission.POST_NOTIFICATIONS",
            "Unrestricted battery" to "dumpsys deviceidle whitelist +$pkg",
        )
        return steps.map { (label, cmd) ->
            val r = try {
                RootShell.run(cmd)
            } catch (e: java.io.IOException) {
                RootShell.Result(-1, "", e.message ?: "")
            }
            GrantStep(label, r.ok, cmd, r.output.trim())
        }
    }

    companion object {
        private const val TAG = "EngineController"
    }
}
