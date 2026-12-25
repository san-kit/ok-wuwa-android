package com.okww.engine.app

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.BufferedReader
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The engine's loopback server: slow clients, accept errors, connection ids. */
class IpcServerTest {
    private val servers = ArrayList<IpcServer>()

    @AfterTest
    fun cleanup() {
        servers.forEach { it.stop() }
    }

    private class Started(val server: IpcServer, val port: Int)

    private fun start(
        handler: (Long, String, JsonObject) -> JsonElement = { _, _, _ -> JsonObject(emptyMap()) },
        onClosed: (Long) -> Unit = {},
        open: () -> ServerSocket = { IpcServer.openLoopback(0) },
    ): Started {
        var bound: ServerSocket? = null
        val s = IpcServer(0, "secret", { buildJsonObject { put("v", 1) } }, handler, onClosed, { open().also { bound = it } })
        s.start()
        servers += s
        return Started(s, bound!!.localPort)
    }

    /** Connects, authenticates and reads the hello. */
    private fun client(port: Int): Pair<Socket, BufferedReader> {
        val sock = Socket("127.0.0.1", port)
        sock.soTimeout = 5_000
        val w = sock.getOutputStream().bufferedWriter()
        w.write("{\"auth\":\"secret\"}\n")
        w.flush()
        val r = sock.getInputStream().bufferedReader()
        val hello = r.readLine()
        assertTrue(hello != null && hello.contains("\"hello\""), "hello: $hello")
        return sock to r
    }

    @Test
    fun aClientThatStopsReadingDoesNotBlockTheEngine() {
        val closed = CountDownLatch(1)
        val started = start(onClosed = { closed.countDown() })
        val (sock, _) = client(started.port) // and never reads again (a frozen app)
        val line = JsonPrimitive("x".repeat(1_000))
        val done = CountDownLatch(1)
        // engine threads broadcast every log line: they used to block in the socket write once its buffers were full
        Thread {
            repeat(20_000) { started.server.broadcast("log", line) }
            done.countDown()
        }.apply { isDaemon = true; start() }
        assertTrue(done.await(15, TimeUnit.SECONDS), "broadcast returned without waiting for the client")
        assertTrue(closed.await(10, TimeUnit.SECONDS), "the client that fell behind was disconnected")
        assertEquals(0, started.server.clientCount)
        sock.close()
    }

    @Test
    fun aReplyLargerThanTheBacklogLimitReachesAReadingClient() {
        // templates.image without maxWidth (the Markup editor): a full-size PNG as base64, larger than the limit
        val big = "x".repeat((IpcServer.MAX_QUEUED_CHARS + 2_000_000).toInt())
        val closed = CountDownLatch(1)
        val started = start(handler = { _, _, _ -> JsonPrimitive(big) }, onClosed = { closed.countDown() })
        val (sock, r) = client(started.port)
        sock.soTimeout = 20_000
        val logs = Thread { repeat(2_000) { started.server.broadcast("log", JsonPrimitive("log line $it")) } }
        sock.getOutputStream().write("{\"id\":7,\"cmd\":\"templates.image\"}\n".toByteArray())
        sock.getOutputStream().flush()
        logs.start() // log events keep coming while the reply is written
        var reply: String? = null
        while (reply == null) {
            val line = r.readLine() ?: break
            if (line.contains("\"id\":7")) reply = line
        }
        logs.join(10_000)
        assertTrue(reply != null && reply.length > big.length, "the reply arrived whole (${reply?.length})")
        assertEquals(1, started.server.clientCount, "the client is still connected")
        assertEquals(1L, closed.count, "not disconnected")
        sock.close()
    }

    @Test
    fun theListenerKeepsGoingAfterAcceptErrors() {
        var failuresLeft = 2
        val started = start(open = {
            object : ServerSocket() {
                override fun accept(): Socket {
                    if (failuresLeft-- > 0) throw IOException("simulated accept failure")
                    return super.accept()
                }
            }.apply {
                reuseAddress = true
                bind(InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 16)
            }
        })
        // the listener quit at the first failure: the connection then waited for a hello that never came
        val (sock, _) = client(started.port)
        sock.close()
    }

    @Test
    fun aClosedConnectionIsReportedOnceWithItsId() {
        val requestIds = LinkedBlockingQueue<Long>()
        val closedIds = LinkedBlockingQueue<Long>()
        val started = start(handler = { id, _, _ -> requestIds += id; JsonObject(emptyMap()) }, onClosed = { closedIds += it })
        val (sock, r) = client(started.port)
        sock.getOutputStream().write("{\"id\":1,\"cmd\":\"ping\"}\n".toByteArray())
        sock.getOutputStream().flush()
        assertTrue(r.readLine().contains("\"id\":1"))
        val id = requestIds.poll(5, TimeUnit.SECONDS)
        sock.close()
        assertEquals(id, closedIds.poll(5, TimeUnit.SECONDS))
        assertNull(closedIds.poll(500, TimeUnit.MILLISECONDS), "reported once")
    }
}
