package com.okww.engine.app

import com.okww.engine.task.CaptureSource
import com.okww.engine.task.TouchDevice
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.opencv.core.Mat
import java.net.ServerSocket
import java.net.Socket
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The floating panel pauses the engine while it is open. That pause belongs to the panel's connection: if the app
 * dies with the panel open, the engine resumes instead of keeping the task paused with nobody left to resume it.
 */
class PanelPauseTest {
    init {
        nu.pattern.OpenCV.loadLocally()
    }

    private class FakePlatform : Platform {
        override val versionName = "test"
        override val versionCode = 0
        override val apkPath = ""
        override val apkMtime = 0L
        override val pid get() = ProcessHandle.current().pid()
        override fun isAppInFront(pkg: String) = true
        override fun launchApp(pkg: String) = true
        override fun appPid(pkg: String): Long? = 1234L
        override fun exit() {}
    }

    private val dir = Files.createTempDirectory("okww-pause").toFile()
    private val cores = ArrayList<EngineCore>()
    private val servers = ArrayList<IpcServer>()

    @AfterTest
    fun cleanup() {
        servers.forEach { it.stop() }
        cores.forEach { runCatching { it.executor.stop() } }
        dir.deleteRecursively()
    }

    private fun core(): EngineCore {
        val capture = object : CaptureSource {
            override fun nextFrame(afterNanos: Long, timeoutMs: Long): Mat? = null
        }
        val touch = object : TouchDevice {
            override val displayWidth = 3168
            override val displayHeight = 1440
            override fun down(id: Int, x: Float, y: Float) = true
            override fun move(id: Int, x: Float, y: Float) = true
            override fun up(id: Int) = true
            override fun cancelAll() {}
            override fun key(keyCode: Int, down: Boolean) = true
        }
        return EngineCore(FakePlatform(), capture, touch, emptyList(), dir, { null }, { null }).also { cores += it }
    }

    private val auto = buildJsonObject { put("auto", true) }
    private val plain = JsonObject(emptyMap())

    private fun waitFor(timeoutMs: Long, cond: () -> Boolean): Boolean {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            if (cond()) return true
            Thread.sleep(50)
        }
        return cond()
    }

    @Test
    fun thePanelsPauseEndsWhenItsConnectionCloses() {
        val core = core()
        core.handle("pause", auto, 1)
        assertTrue(core.executor.paused)
        core.onClientClosed(2)
        assertTrue(core.executor.paused, "another connection closing changes nothing")
        core.onClientClosed(1)
        assertFalse(core.executor.paused, "resumed when the panel's connection closed")
    }

    @Test
    fun aPlainPauseIsKept() {
        val core = core()
        core.handle("pause", plain, 1) // the app's Pause button
        core.onClientClosed(1)
        assertTrue(core.executor.paused)
    }

    @Test
    fun stayPausedAfterClosingKeepsThePause() {
        val core = core()
        core.handle("pause", auto, 1)
        core.handle("pause", plain, 1) // "Stay paused after closing"
        core.onClientClosed(1)
        assertTrue(core.executor.paused)
    }

    @Test
    fun aResumedPanelPauseIsForgotten() {
        val core = core()
        core.handle("pause", auto, 1)
        core.handle("resume", plain, 1)
        core.handle("pause", plain, 3) // paused again, from elsewhere
        core.onClientClosed(1)
        assertTrue(core.executor.paused)
    }

    @Test
    fun theEngineResumesWhenThePanelsAppDisconnects() {
        // through the IPC server, as ServerMain wires it
        val core = core()
        var bound: ServerSocket? = null
        val ipc = IpcServer(0, "secret", core::helloJson, { id, cmd, args -> core.handle(cmd, args, id) }, core::onClientClosed,
            { IpcServer.openLoopback(0).also { bound = it } })
        ipc.start()
        servers += ipc
        fun connect(): Pair<Socket, java.io.BufferedReader> {
            val sock = Socket("127.0.0.1", bound!!.localPort)
            sock.soTimeout = 5_000
            val r = sock.getInputStream().bufferedReader()
            sock.getOutputStream().write("{\"auth\":\"secret\"}\n".toByteArray())
            assertTrue(r.readLine().contains("\"hello\""))
            return sock to r
        }
        // another connection first (connection 1), then the panel's app (connection 2), whose pause request has id 1:
        // taking the request id for the connection meant that closing connection 1 resumed and closing the panel's did
        // not (the engine stayed paused after the app was killed with the panel open)
        val (other, _) = connect()
        val (panel, r) = connect()
        panel.getOutputStream().write("{\"id\":1,\"cmd\":\"pause\",\"args\":{\"auto\":true}}\n".toByteArray())
        while (!r.readLine().contains("\"id\":1")) Unit
        assertTrue(core.executor.paused)

        other.close()
        Thread.sleep(500)
        assertTrue(core.executor.paused, "another connection closing keeps the panel's pause")

        panel.close() // the app process died with the panel open
        assertTrue(waitFor(5_000) { !core.executor.paused }, "resumed after the disconnect")
    }
}
