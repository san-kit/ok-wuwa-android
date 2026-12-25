package com.okww.engine.app

import com.okww.engine.task.CaptureSource
import com.okww.engine.task.TouchDevice
import com.okww.engine.ww.WWGame
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.opencv.core.Mat
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Basic Options: Trigger Interval, Exit App when Game Exits (game process monitor). */
class BasicOptionsTest {
    init {
        nu.pattern.OpenCV.loadLocally()
    }

    private class FakePlatform : Platform {
        @Volatile var gamePid: Long? = 1234L
        @Volatile var exited = false
        override val versionName = "test"
        override val versionCode = 0
        override val apkPath = ""
        override val apkMtime = 0L
        override val pid get() = ProcessHandle.current().pid()
        override fun isAppInFront(pkg: String) = true
        override fun launchApp(pkg: String) = true
        override fun appPid(pkg: String): Long? = gamePid
        override fun exit() {
            exited = true
        }
    }

    private val dir = Files.createTempDirectory("okww-basic").toFile()
    private val cores = ArrayList<EngineCore>()

    @AfterTest
    fun cleanup() {
        cores.forEach { runCatching { it.executor.stop() } }
        dir.deleteRecursively()
    }

    private fun core(platform: FakePlatform): Pair<EngineCore, MutableList<Pair<String, JsonElement>>> {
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
        val core = EngineCore(platform, capture, touch, emptyList(), dir, { null }, { null })
        cores += core
        val events = CopyOnWriteArrayList<Pair<String, JsonElement>>()
        core.addEventListener { e, d -> events += e to d }
        return core to events
    }

    private fun setBasic(core: EngineCore, key: String, value: JsonElement) {
        val r = core.handle("setGlobalConfig", buildJsonObject {
            put("option", WWGame.BASIC_OPTION); put("key", key); put("value", value)
        }).jsonObject
        assertEquals("null", r["error"].toString(), "set $key")
    }

    private fun waitFor(timeoutMs: Long, cond: () -> Boolean): Boolean {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            if (cond()) return true
            Thread.sleep(100)
        }
        return cond()
    }

    @Test
    fun triggerIntervalIsApplied() {
        val (core, _) = core(FakePlatform())
        assertEquals(1L, core.executor.triggerIntervalMs)
        setBasic(core, WWGame.TRIGGER_INTERVAL, JsonPrimitive(250))
        assertEquals(250L, core.executor.triggerIntervalMs)
    }

    @Test
    fun gameExitNotifiesOrExits() {
        val platform = FakePlatform()
        val (core, events) = core(platform)
        // option off: a "Game Exited" notification, the engine keeps running
        Thread.sleep(5_500) // first monitor pass sees the game
        platform.gamePid = null
        assertTrue(waitFor(8_000) { events.any { it.first == "notify" } }, "game exited notification")
        val n = events.first { it.first == "notify" }.second.jsonObject
        assertEquals("Game Exited", n["title"]!!.jsonPrimitive.content)
        assertTrue(events.none { it.first == "exit" })
        assertTrue(!platform.exited)

        // option on: the next exit stops the engine
        setBasic(core, WWGame.EXIT_WHEN_GAME_EXITS, JsonPrimitive(true))
        platform.gamePid = 99L
        Thread.sleep(3_500)
        platform.gamePid = null
        assertTrue(waitFor(8_000) { events.any { it.first == "exit" } }, "exit event")
        assertEquals("game exited", events.first { it.first == "exit" }.second.jsonObject["reason"]!!.jsonPrimitive.content)
        assertTrue(waitFor(3_000) { platform.exited }, "engine shut down")
    }

    @Test
    fun oneMissingCheckIsNotAnExit() {
        val platform = FakePlatform()
        val (_, events) = core(platform)
        Thread.sleep(5_500)
        // gone for a single check (~3 s cadence): no notification
        platform.gamePid = null
        Thread.sleep(1_200)
        platform.gamePid = 1234L
        Thread.sleep(6_500)
        assertTrue(events.none { it.first == "notify" || it.first == "exit" }, "events: ${events.map { it.first }}")
    }
}
