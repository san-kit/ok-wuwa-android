package com.okww.engine.app

import com.okww.engine.core.Log
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Loopback JSON-lines server (see docs/ipc.md). One reader and one writer thread per client; requests are handled
 * on a small worker pool so a slow command (OCR, screenshot) does not block other clients. Events are broadcast to
 * all authenticated clients.
 */
class IpcServer(
    private val port: Int,
    private val token: String,
    private val helloData: () -> JsonObject,
    /** Runs a request; [clientId] identifies the connection it came on (see [onClientClosed]). */
    private val handler: (clientId: Long, cmd: String, args: JsonObject) -> JsonElement,
    /** A client's connection closed: once per client, not while the server stops. */
    private val onClientClosed: (clientId: Long) -> Unit = {},
    /** Opens the listening socket (tests inject failures). */
    private val openServer: (port: Int) -> ServerSocket = { p -> openLoopback(p) },
) {
    private val tag = "IpcServer"
    private val clients = CopyOnWriteArrayList<Client>()
    private val workers = Executors.newFixedThreadPool(4) { r -> Thread(r, "ipc-worker").apply { isDaemon = true } }
    private val nextClientId = AtomicLong(0)
    @Volatile
    private var server: ServerSocket? = null
    @Volatile
    private var running = false

    fun start() {
        val s = openServer(port)
        server = s
        running = true
        Thread({ acceptLoop(s) }, "ipc-accept").apply { isDaemon = true; start() }
        Log.i(tag, "listening on 127.0.0.1:$port")
    }

    fun stop() {
        running = false
        try {
            server?.close()
        } catch (_: Throwable) {
        }
        for (c in clients) c.close()
        workers.shutdownNow()
    }

    val clientCount get() = clients.size

    fun broadcast(event: String, data: JsonElement) {
        if (clients.isEmpty()) return
        val line = json.encodeToString(JsonElement.serializer(), buildJsonObject {
            put("event", event)
            put("data", data)
        })
        for (c in clients) if (c.authed) c.send(line)
    }

    /**
     * Accepts clients until [stop]. A failed accept, or a listening socket closed under it, is retried with a
     * back-off: the engine keeps running after this loop ends, so a listener that quit left the app with nothing to
     * connect to ("Connection refused") until the engine was restarted.
     */
    private fun acceptLoop(first: ServerSocket) {
        var s = first
        var failures = 0
        while (running) {
            if (s.isClosed) {
                s = try {
                    openServer(port).also {
                        server = it
                        Log.i(tag, "listening again on 127.0.0.1:$port")
                    }
                } catch (t: Throwable) {
                    failures++
                    if (running) Log.w(tag, "reopening the listener failed: $t")
                    if (!backOff(failures)) break
                    continue
                }
            }
            val sock = try {
                s.accept()
            } catch (t: Throwable) {
                if (!running) break
                failures++
                Log.w(tag, "accept failed: $t")
                if (!backOff(failures)) break
                continue
            }
            failures = 0
            try {
                val c = Client(sock, nextClientId.incrementAndGet())
                clients += c
                c.start()
            } catch (t: Throwable) {
                Log.w(tag, "client setup failed: $t")
                runCatching { sock.close() }
            }
        }
    }

    /** 0.2 s, 0.4 s … up to 2 s; false when interrupted or stopped. */
    private fun backOff(failures: Int): Boolean {
        try {
            Thread.sleep(minOf(200L * failures, 2_000L))
        } catch (_: InterruptedException) {
            return false
        }
        return running
    }

    /**
     * One connection. Replies and events are queued and written by the client's own writer thread, so the thread
     * that logs or broadcasts never waits on a socket: a client that stopped reading used to block whichever engine
     * thread logged next, the task thread included. A client more than [MAX_QUEUED_CHARS] of events behind is dropped.
     */
    private inner class Client(val sock: Socket, val id: Long) {
        @Volatile
        var authed = false
        private val closed = AtomicBoolean(false)
        private val outbox = LinkedBlockingQueue<Out>()
        private val queuedChars = AtomicLong(0)
        private val writer = BufferedWriter(OutputStreamWriter(sock.getOutputStream(), Charsets.UTF_8))

        fun start() {
            Thread({ writeLoop() }, "ipc-writer").apply { isDaemon = true; start() }
            Thread({ readLoop() }, "ipc-client").apply { isDaemon = true; start() }
        }

        /**
         * Queues [line]. Events ([counted]) make up the backlog that gets a client dropped. Replies to the client's own
         * requests do not count: one can be larger than [MAX_QUEUED_CHARS] (a full-size PNG for the Markup editor is
         * ~5 MB of base64), and while it waited the next log event disconnected the app as a client that stopped
         * reading. A frozen client sends no requests, so its backlog still only grows by events.
         */
        fun send(line: String, counted: Boolean = true) {
            if (closed.get()) return
            if (counted && queuedChars.addAndGet(line.length + 1L) > MAX_QUEUED_CHARS) {
                close()
                // after close(): the warning's own log event no longer goes to this client
                Log.w(tag, "client $id stopped reading, disconnected")
                return
            }
            outbox.offer(Out(line, counted))
        }

        private fun writeLoop() {
            try {
                while (!closed.get()) {
                    var out = outbox.poll(1, TimeUnit.SECONDS) ?: continue
                    while (true) {
                        writer.write(out.line)
                        writer.write("\n")
                        if (out.counted) queuedChars.addAndGet(-(out.line.length + 1L))
                        out = outbox.poll() ?: break
                    }
                    writer.flush()
                }
            } catch (_: Throwable) {
            } finally {
                close()
            }
        }

        fun close() {
            if (!closed.compareAndSet(false, true)) return
            clients.remove(this)
            try {
                sock.close()
            } catch (_: Throwable) {
            }
            outbox.clear()
            if (running) {
                try {
                    onClientClosed(id)
                } catch (t: Throwable) {
                    Log.w(tag, "client $id close handler failed: $t")
                }
            }
        }

        fun readLoop() {
            try {
                sock.tcpNoDelay = true
                sock.soTimeout = 10_000
                val reader = BufferedReader(InputStreamReader(sock.getInputStream(), Charsets.UTF_8))
                // --- auth
                val first = try {
                    reader.readLine()
                } catch (_: SocketTimeoutException) {
                    null
                } ?: return close()
                val auth = runCatching { (json.parseToJsonElement(first) as JsonObject)["auth"]?.jsonPrimitive?.content }.getOrNull()
                if (auth == null || !constantTimeEquals(auth, token)) {
                    Log.w(tag, "client rejected (bad token)")
                    return close()
                }
                authed = true
                sock.soTimeout = 0
                send(json.encodeToString(JsonElement.serializer(), buildJsonObject {
                    put("event", "hello")
                    put("data", helloData())
                }), counted = false)
                // --- requests
                while (running) {
                    val line = reader.readLine() ?: break
                    if (line.isBlank()) continue
                    val req = runCatching { json.parseToJsonElement(line) as JsonObject }.getOrNull() ?: continue
                    workers.execute { handle(req) }
                }
            } catch (_: Throwable) {
            } finally {
                close()
            }
        }

        private fun handle(req: JsonObject) {
            // the request's own number, echoed in the reply; not this connection's [id], which the handler gets
            val reqId = req["id"]?.let { (it as? JsonPrimitive)?.longOrNull } ?: -1L
            val cmd = (req["cmd"] as? JsonPrimitive)?.content ?: ""
            val args = req["args"] as? JsonObject ?: JsonObject(emptyMap())
            val resp = try {
                val data = handler(id, cmd, args)
                buildJsonObject {
                    put("id", reqId)
                    put("ok", true)
                    put("data", data)
                }
            } catch (t: Throwable) {
                if (t !is IllegalArgumentException) Log.e(tag, "command $cmd failed", t)
                buildJsonObject {
                    put("id", reqId)
                    put("ok", false)
                    put("error", t.message ?: t.javaClass.simpleName)
                }
            }
            send(json.encodeToString(JsonElement.serializer(), resp), counted = false)
        }
    }

    /** A queued line; [counted]: an event, part of the backlog limit (replies are not). */
    private class Out(val line: String, val counted: Boolean)

    companion object {
        val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

        /** How far (characters queued) a client may fall behind before it is disconnected. */
        const val MAX_QUEUED_CHARS = 4_000_000L

        /** 127.0.0.1:[port]; address reuse is set before binding, so a restarted engine can take the port at once. */
        fun openLoopback(port: Int): ServerSocket = ServerSocket().apply {
            reuseAddress = true
            bind(InetSocketAddress(InetAddress.getByName("127.0.0.1"), port), 16)
        }

        fun constantTimeEquals(a: String, b: String): Boolean {
            if (a.length != b.length) return false
            var r = 0
            for (i in a.indices) r = r or (a[i].code xor b[i].code)
            return r == 0
        }

        val NULL: JsonElement = JsonNull
    }
}
