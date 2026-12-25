package com.okww.android.engine

import android.util.Log
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.IOException
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

enum class ConnectionStatus { Idle, Connecting, Connected, Reconnecting }

/**
 * Single, app-scoped connection to the root engine. Call [connect] to keep a connection alive
 * (reconnecting with backoff) and [disconnect] to stop. All I/O runs on [Dispatchers.IO].
 */
class EngineClient(private val host: String = "127.0.0.1") {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _status = MutableStateFlow(ConnectionStatus.Idle)
    val status: StateFlow<ConnectionStatus> = _status.asStateFlow()

    private val _hello = MutableStateFlow<Hello?>(null)
    val hello: StateFlow<Hello?> = _hello.asStateFlow()

    private val _state = MutableStateFlow<EngineState?>(null)
    val state: StateFlow<EngineState?> = _state.asStateFlow()

    /** Live info panel per task id (seeded from State snapshots, updated by `info` events). */
    private val _taskInfo = MutableStateFlow<Map<String, JsonObject>>(emptyMap())
    val taskInfo: StateFlow<Map<String, JsonObject>> = _taskInfo.asStateFlow()

    private val _logs = MutableStateFlow<List<LogLine>>(emptyList())
    val logs: StateFlow<List<LogLine>> = _logs.asStateFlow()

    private val _notifications = MutableSharedFlow<EngineNotification>(extraBufferCapacity = 32)
    val notifications: SharedFlow<EngineNotification> = _notifications.asSharedFlow()

    private val _exitRequests = MutableSharedFlow<String>(extraBufferCapacity = 4)
    /** The engine finished a task with "Exit After Task": it closed the game and is exiting; the app stops too. */
    val exitRequests: SharedFlow<String> = _exitRequests.asSharedFlow()

    private val _blur = MutableStateFlow<BlurEvent?>(null)
    /** Current blur overlay patches (Basic Options › Enable Blur), null when none are shown. */
    val blur: StateFlow<BlurEvent?> = _blur.asStateFlow()

    private val _lastError = MutableStateFlow<String?>(null)
    val lastError: StateFlow<String?> = _lastError.asStateFlow()

    private val _engineStopped = MutableStateFlow(false)
    /**
     * While reconnecting: the last attempts were refused, so nothing listens on the port and the engine process is
     * gone (it crashed or was killed). Retrying alone won't bring it back; it has to be started again.
     */
    val engineStopped: StateFlow<Boolean> = _engineStopped.asStateFlow()

    @Volatile private var token: String = ""
    @Volatile private var port: Int = ENGINE_PORT
    private var loopJob: Job? = null
    @Volatile private var session: Session? = null
    private val nextId = AtomicLong(1)
    private val logSeq = AtomicLong(1)
    private val logLock = Any()

    private class Session(val socket: Socket) {
        lateinit var writer: BufferedWriter
        val writeLock = Mutex()
        val pending = ConcurrentHashMap<Long, CompletableDeferred<JsonElement>>()
        @Volatile var handshakeDone = false

        fun close() {
            runCatching { socket.close() }
            pending.values.forEach { it.completeExceptionally(EngineException("Disconnected")) }
            pending.clear()
        }
    }

    /** Socket of the session being established or running (closed to unblock reads). */
    @Volatile private var activeSession: Session? = null

    val isConnected: Boolean get() = _status.value == ConnectionStatus.Connected

    /** Starts (or retargets) the persistent connection. */
    @Synchronized
    fun connect(token: String, port: Int) {
        val changed = token != this.token || port != this.port
        this.token = token
        this.port = port
        // while reconnecting the loop may be sleeping up to 8 s: a freshly started engine is tried right away
        if (loopJob?.isActive == true && !changed && _status.value != ConnectionStatus.Reconnecting) return
        loopJob?.cancel()
        activeSession?.close()
        loopJob = scope.launch { connectionLoop() }
    }

    @Synchronized
    fun disconnect() {
        loopJob?.cancel()
        loopJob = null
        activeSession?.close()
        session = null
        _status.value = ConnectionStatus.Idle
        _engineStopped.value = false
        _hello.value = null
        _state.value = null
        _taskInfo.value = emptyMap()
        _blur.value = null
    }

    /** Suspends until connected, or returns false after [timeoutMs]. */
    suspend fun awaitConnected(timeoutMs: Long): Boolean =
        withTimeoutOrNull(timeoutMs) { _status.first { it == ConnectionStatus.Connected }; true } ?: false

    private suspend fun connectionLoop() {
        var backoff = 500L
        var first = true
        var refused = 0
        while (currentCoroutineContext().isActive) {
            _status.value = if (first) ConnectionStatus.Connecting else ConnectionStatus.Reconnecting
            first = false
            val s = Session(Socket())
            activeSession = s
            try {
                runSession(s)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                if (currentCoroutineContext().isActive) _lastError.value = e.message ?: e.javaClass.simpleName
                Log.d(TAG, "session ended: $e")
                // ECONNREFUSED: nothing listens on the port any more
                refused = if (e is java.net.ConnectException) refused + 1 else 0
                _engineStopped.value = refused >= REFUSED_BEFORE_STOPPED
            } finally {
                if (session === s) session = null
                if (activeSession === s) activeSession = null
                s.close()
            }
            if (!currentCoroutineContext().isActive) return
            _hello.value = null
            _blur.value = null
            _status.value = ConnectionStatus.Reconnecting
            if (s.handshakeDone) backoff = 500L
            delay(backoff)
            backoff = (backoff * 2).coerceAtMost(8_000L)
        }
    }

    private suspend fun runSession(s: Session) {
        val socket = s.socket
        socket.tcpNoDelay = true
        socket.connect(InetSocketAddress(host, port), 2_000)
        val reader = BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.UTF_8))
        val writer = BufferedWriter(OutputStreamWriter(socket.getOutputStream(), Charsets.UTF_8))
        s.writer = writer
        writer.write(buildJsonObject { put("auth", token) }.toString())
        writer.write("\n")
        writer.flush()

        socket.soTimeout = 5_000
        val helloLine = reader.readLine() ?: throw IOException("Engine closed the connection (wrong token?)")
        val hello = parseHello(helloLine) ?: throw IOException("Unexpected handshake reply")
        socket.soTimeout = 0
        if (!currentCoroutineContext().isActive) return
        s.handshakeDone = true
        session = s
        _hello.value = hello
        _lastError.value = null
        _engineStopped.value = false

        // Read loop runs concurrently with the initial sync requests.
        val syncJob = scope.launch { initialSync() }
        _status.value = ConnectionStatus.Connected
        try {
            while (true) {
                val line = reader.readLine() ?: throw IOException("Engine closed the connection")
                if (line.isBlank()) continue
                handleLine(s, line)
            }
        } finally {
            syncJob.cancel()
        }
    }

    private suspend fun initialSync() {
        runCatching { request("getState").let { applyState(EngineJson.decodeFromJsonElement<EngineState>(it)) } }
            .onFailure { Log.w(TAG, "getState failed", it) }
        val since = System.currentTimeMillis()
        runCatching {
            val data = request("getLogs", buildJsonObject { put("limit", 300) })
            val fetched = data.jsonObject["logs"]?.let { EngineJson.decodeFromJsonElement<List<LogLine>>(it) }.orEmpty()
            synchronized(logLock) {
                val lastFetched = fetched.lastOrNull()?.time ?: 0L
                // Keep lines that arrived as events after the fetched batch.
                val newer = _logs.value.filter { it.time > lastFetched || it.time >= since }
                val merged = (fetched.onEach { it.seq = logSeq.getAndIncrement() } + newer).takeLast(MAX_LOGS)
                _logs.value = merged
            }
        }.onFailure { Log.w(TAG, "getLogs failed", it) }
    }

    private fun parseHello(line: String): Hello? = runCatching {
        val obj = EngineJson.parseToJsonElement(line).jsonObject
        if (obj["event"]?.jsonPrimitive?.contentOrNull != "hello") return null
        EngineJson.decodeFromJsonElement<Hello>(obj["data"] ?: JsonObject(emptyMap()))
    }.getOrNull()

    private fun handleLine(s: Session, line: String) {
        val obj = runCatching { EngineJson.parseToJsonElement(line).jsonObject }.getOrNull() ?: return
        val id = obj["id"]?.jsonPrimitive?.longOrNull
        if (id != null) {
            val deferred = s.pending.remove(id) ?: return
            val ok = (obj["ok"] as? JsonPrimitive)?.contentOrNull == "true"
            if (ok) deferred.complete(obj["data"] ?: JsonNull)
            else deferred.completeExceptionally(
                EngineException(obj["error"]?.jsonPrimitive?.contentOrNull ?: "Request failed")
            )
            return
        }
        val data = obj["data"] ?: JsonNull
        try {
            when (obj["event"]?.jsonPrimitive?.contentOrNull) {
                "state" -> applyState(EngineJson.decodeFromJsonElement(data))
                "info" -> {
                    val ev = EngineJson.decodeFromJsonElement<InfoEvent>(data)
                    _taskInfo.update { it + (ev.task to ev.info) }
                }
                "log" -> appendLog(EngineJson.decodeFromJsonElement(data))
                "notify" -> _notifications.tryEmit(EngineJson.decodeFromJsonElement(data))
                "exit" -> _exitRequests.tryEmit((data as? JsonObject)?.get("reason")?.jsonPrimitive?.contentOrNull ?: "exit")
                "blur" -> _blur.value = EngineJson.decodeFromJsonElement<BlurEvent>(data)
                "blurClear" -> _blur.value = null
            }
        } catch (e: Exception) {
            Log.w(TAG, "bad event: $line", e)
        }
    }

    private fun applyState(state: EngineState) {
        _state.value = state
        _taskInfo.update { old ->
            val m = old.toMutableMap()
            state.tasks.forEach { t -> if (t.info.isNotEmpty() || t.id !in m) m[t.id] = t.info }
            m
        }
    }

    private fun appendLog(line: LogLine) {
        line.seq = logSeq.getAndIncrement()
        synchronized(logLock) {
            val cur = _logs.value
            _logs.value = if (cur.size >= MAX_LOGS) cur.subList(cur.size - MAX_LOGS + 1, cur.size) + line else cur + line
        }
    }

    fun clearLogs() = synchronized(logLock) { _logs.value = emptyList() }

    /** Sends a request and returns its `data`. Throws [EngineException] on error/timeout. */
    suspend fun request(cmd: String, args: JsonObject? = null, timeoutMs: Long = 10_000): JsonElement {
        val s = session ?: throw EngineException("Not connected to the engine")
        val id = nextId.getAndIncrement()
        val deferred = CompletableDeferred<JsonElement>()
        s.pending[id] = deferred
        val msg = buildJsonObject {
            put("id", id)
            put("cmd", cmd)
            if (args != null) put("args", args)
        }.toString()
        try {
            withContext(Dispatchers.IO) {
                s.writeLock.withLock {
                    s.writer.write(msg)
                    s.writer.write("\n")
                    s.writer.flush()
                }
            }
            return withTimeout(timeoutMs) { deferred.await() }
        } catch (e: TimeoutCancellationException) {
            throw EngineException("Engine did not answer '$cmd' in time")
        } catch (e: IOException) {
            throw EngineException("Connection error: ${e.message}")
        } finally {
            s.pending.remove(id)
        }
    }

    /** Like [request] but returns the error message (or null on success) instead of throwing. */
    suspend fun tryRequest(cmd: String, args: JsonObject? = null, timeoutMs: Long = 10_000): String? =
        try {
            request(cmd, args, timeoutMs); null
        } catch (e: EngineException) {
            e.message
        }

    // ---- Convenience commands ----

    suspend fun startTask(task: String, exitAfter: Boolean = false) = tryRequest("startTask", buildJsonObject {
        put("task", task)
        if (exitAfter) put("exitAfter", true)
    })
    suspend fun stopTask() = tryRequest("stopTask")
    /** Stops [task] if it runs, or removes it from the queue. */
    suspend fun stopTask(task: String) = tryRequest("stopTask", buildJsonObject { put("task", task) })
    /**
     * [auto]: the floating panel's pause. The engine ties it to this connection and resumes by itself if the
     * connection closes, so an app that dies with the panel open can't leave a task paused for good.
     */
    suspend fun pause(auto: Boolean = false) = tryRequest("pause", if (auto) buildJsonObject { put("auto", true) } else null)
    suspend fun resume() = tryRequest("resume")

    /** [resume] on the client's own scope: still sent when the caller's scope (a stopping service) is cancelled. */
    fun resumeInBackground() {
        scope.launch { resume()?.let { Log.w(TAG, "resume failed: $it") } }
    }
    suspend fun setTriggerEnabled(task: String, enabled: Boolean) =
        tryRequest("setTriggerEnabled", buildJsonObject { put("task", task); put("enabled", enabled) })

    suspend fun resetConfig(task: String) = tryRequest("resetConfig", buildJsonObject { put("task", task) })

    /** Returns the config error (from the response or the transport), null on success. */
    suspend fun setConfig(task: String, key: String, value: JsonElement): String? =
        configRequest("setConfig", buildJsonObject { put("task", task); put("key", key); put("value", value) })

    suspend fun setGlobalConfig(option: String, key: String, value: JsonElement): String? =
        configRequest("setGlobalConfig", buildJsonObject { put("option", option); put("key", key); put("value", value) })

    private suspend fun configRequest(cmd: String, args: JsonObject): String? = try {
        val data = request(cmd, args)
        (data as? JsonObject)?.get("error")?.let { (it as? JsonPrimitive)?.contentOrNull }
    } catch (e: EngineException) {
        e.message
    }

    suspend fun screenshot(maxWidth: Int = 960, quality: Int = 70): Screenshot =
        EngineJson.decodeFromJsonElement(
            request("screenshot", buildJsonObject { put("maxWidth", maxWidth); put("quality", quality) }, 15_000)
        )

    suspend fun shutdown() = tryRequest("shutdown", timeoutMs = 3_000)

    companion object {
        private const val TAG = "EngineClient"
        const val MAX_LOGS = 2000
        /** Refused attempts in a row (about 3.5 s with the back-off) before [engineStopped]. */
        const val REFUSED_BEFORE_STOPPED = 3

        /**
         * One-shot handshake on a temporary socket: returns the engine's hello, or null if nothing
         * answers / the token is rejected. Optionally sends `shutdown` on that connection.
         */
        suspend fun probe(
            token: String,
            port: Int = ENGINE_PORT,
            timeoutMs: Int = 1_500,
            shutdown: Boolean = false,
        ): Hello? = withContext(Dispatchers.IO) {
            try {
                Socket().use { socket ->
                    socket.connect(InetSocketAddress("127.0.0.1", port), timeoutMs)
                    socket.soTimeout = timeoutMs
                    val w = BufferedWriter(OutputStreamWriter(socket.getOutputStream(), Charsets.UTF_8))
                    val r = BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.UTF_8))
                    w.write(buildJsonObject { put("auth", token) }.toString() + "\n")
                    w.flush()
                    val line = r.readLine() ?: return@use null
                    val obj = EngineJson.parseToJsonElement(line).jsonObject
                    if (obj["event"]?.jsonPrimitive?.contentOrNull != "hello") return@use null
                    val hello = EngineJson.decodeFromJsonElement<Hello>(obj["data"] ?: JsonObject(emptyMap()))
                    if (shutdown) {
                        w.write("""{"id":1,"cmd":"shutdown"}""" + "\n")
                        w.flush()
                        runCatching { r.readLine() }
                    }
                    hello
                }
            } catch (e: Exception) {
                null
            }
        }

        /** True if something accepts TCP connections on the port. */
        suspend fun portOpen(port: Int = ENGINE_PORT): Boolean = withContext(Dispatchers.IO) {
            try {
                Socket().use { it.connect(InetSocketAddress("127.0.0.1", port), 500) }
                true
            } catch (e: IOException) {
                false
            }
        }
    }
}
