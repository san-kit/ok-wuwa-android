package com.okww.android.engine

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * A minimal engine for app tests: answers the handshake, `getState` and `getLogs`, and records every request.
 * [stateAfter] may answer a request with a `state` event sent right after the reply (as the engine does on a pause).
 */
class FakeEngine(@Volatile var stateJson: String = """{"paused":false}""", port: Int = 0) : AutoCloseable {
    private val server = ServerSocket().apply {
        reuseAddress = true
        bind(InetSocketAddress(InetAddress.getByName("127.0.0.1"), port))
    }
    private val sockets = CopyOnWriteArrayList<Socket>()
    private val requests = LinkedBlockingQueue<JsonObject>()
    val port: Int get() = server.localPort

    /** Request name -> the `state` event data to send after the reply, or null for none. */
    @Volatile
    var stateAfter: (cmd: String) -> String? = { null }

    init {
        thread(isDaemon = true, name = "fake-engine") {
            while (!server.isClosed) {
                val s = try {
                    server.accept()
                } catch (_: Exception) {
                    break
                }
                sockets += s
                thread(isDaemon = true, name = "fake-engine-client") { serve(s) }
            }
        }
    }

    private fun serve(s: Socket) {
        try {
            val r = s.getInputStream().bufferedReader()
            val w = s.getOutputStream().bufferedWriter()
            r.readLine() ?: return // auth
            w.write("""{"event":"hello","data":{"version":"test"}}""" + "\n")
            w.flush()
            while (true) {
                val line = r.readLine() ?: break
                val req = Json.parseToJsonElement(line).jsonObject
                val id = req["id"]!!.jsonPrimitive.long
                val cmd = req["cmd"]?.jsonPrimitive?.content ?: ""
                val data = when (cmd) {
                    "getState" -> stateJson
                    "getLogs" -> """{"logs":[]}"""
                    else -> "{}"
                }
                w.write("""{"id":$id,"ok":true,"data":$data}""" + "\n")
                stateAfter(cmd)?.let {
                    stateJson = it
                    w.write("""{"event":"state","data":$it}""" + "\n")
                }
                w.flush()
                requests += req
            }
        } catch (_: Exception) {
        } finally {
            runCatching { s.close() }
        }
    }

    /** The next request for [cmd] within [timeoutMs] (others are skipped); [pump] runs between polls. */
    fun awaitRequest(cmd: String, timeoutMs: Long = 5_000, pump: () -> Unit = {}): JsonObject? {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            pump()
            val req = requests.poll(20, TimeUnit.MILLISECONDS) ?: continue
            if (req["cmd"]?.jsonPrimitive?.content == cmd) return req
        }
        return null
    }

    override fun close() {
        runCatching { server.close() }
        sockets.forEach { runCatching { it.close() } }
    }
}
