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
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors

/**
 * Loopback JSON-lines server (see docs/ipc.md). One reader thread per client; requests are handled on a small
 * worker pool so a slow command (OCR, screenshot) does not block other clients. Events are broadcast to all
 * authenticated clients.
 */
class IpcServer(
    private val port: Int,
    private val token: String,
    private val helloData: () -> JsonObject,
    private val handler: (cmd: String, args: JsonObject) -> JsonElement,
) {
    private val tag = "IpcServer"
    private val clients = CopyOnWriteArrayList<Client>()
    private val workers = Executors.newFixedThreadPool(4) { r -> Thread(r, "ipc-worker").apply { isDaemon = true } }
    private var server: ServerSocket? = null
    @Volatile
    private var running = false

    fun start() {
        val s = ServerSocket(port, 16, InetAddress.getByName("127.0.0.1"))
        s.reuseAddress = true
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

    private fun acceptLoop(s: ServerSocket) {
        while (running) {
            val sock = try {
                s.accept()
            } catch (t: Throwable) {
                if (running) Log.w(tag, "accept failed: $t")
                break
            }
            val c = Client(sock)
            clients += c
            Thread({ c.readLoop() }, "ipc-client").apply { isDaemon = true; start() }
        }
    }

    private inner class Client(val sock: Socket) {
        @Volatile
        var authed = false
        private val writer = BufferedWriter(OutputStreamWriter(sock.getOutputStream(), Charsets.UTF_8))
        private val writeLock = Any()

        fun send(line: String) {
            try {
                synchronized(writeLock) {
                    writer.write(line)
                    writer.write("\n")
                    writer.flush()
                }
            } catch (t: Throwable) {
                close()
            }
        }

        fun close() {
            clients.remove(this)
            try {
                sock.close()
            } catch (_: Throwable) {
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
                }))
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
            val id = req["id"]?.let { (it as? JsonPrimitive)?.longOrNull } ?: -1L
            val cmd = (req["cmd"] as? JsonPrimitive)?.content ?: ""
            val args = req["args"] as? JsonObject ?: JsonObject(emptyMap())
            val resp = try {
                val data = handler(cmd, args)
                buildJsonObject {
                    put("id", id)
                    put("ok", true)
                    put("data", data)
                }
            } catch (t: Throwable) {
                if (t !is IllegalArgumentException) Log.e(tag, "command $cmd failed", t)
                buildJsonObject {
                    put("id", id)
                    put("ok", false)
                    put("error", t.message ?: t.javaClass.simpleName)
                }
            }
            send(json.encodeToString(JsonElement.serializer(), resp))
        }
    }

    companion object {
        val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

        fun constantTimeEquals(a: String, b: String): Boolean {
            if (a.length != b.length) return false
            var r = 0
            for (i in a.indices) r = r or (a[i].code xor b[i].code)
            return r == 0
        }

        val NULL: JsonElement = JsonNull
    }
}
