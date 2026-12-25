package com.okww.engine.app

import com.okww.engine.task.CaptureSource
import com.okww.engine.task.TouchDevice
import com.okww.engine.ww.WWGlobals
import kotlinx.serialization.json.put
import org.opencv.core.Mat
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Game start-up detection: while a fresh game process starts, phone tasks must not press BACK (it quits the game). */
class GameStartTest {
    init {
        nu.pattern.OpenCV.loadLocally()
    }

    private class FakePlatform(@Volatile var gamePid: Long?, @Volatile var inFront: Boolean = true) : Platform {
        @Volatile var launches = 0
        override val versionName = "test"
        override val versionCode = 0
        override val apkPath = ""
        override val apkMtime = 0L
        override val pid get() = ProcessHandle.current().pid()
        override fun isAppInFront(pkg: String) = inFront
        override fun launchApp(pkg: String): Boolean {
            launches++
            return true
        }
        override fun appPid(pkg: String): Long? = gamePid
    }

    private val dir = Files.createTempDirectory("okww-gamestart").toFile()
    private val cores = ArrayList<EngineCore>()

    @BeforeTest
    fun reset() {
        WWGlobals.loggedIn = false
        WWGlobals.gameStartedAt = 0.0
    }

    @AfterTest
    fun cleanup() {
        cores.forEach { runCatching { it.executor.stop() } }
        dir.deleteRecursively()
        reset()
    }

    private fun core(platform: FakePlatform): EngineCore {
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
        return EngineCore(platform, capture, touch, emptyList(), dir, { null }, { null }).also { cores += it }
    }

    @Test
    fun launchingAClosedGameMarksAStart() {
        val platform = FakePlatform(gamePid = null, inFront = false)
        val core = core(platform)
        WWGlobals.loggedIn = true
        assertFalse(core.ensureGameInFront())
        assertEquals(1, platform.launches)
        assertTrue(WWGlobals.gameStarting(), "starting after launching a closed game")
        // the HUD was seen: start-up is over
        WWGlobals.loggedIn = true
        assertFalse(WWGlobals.gameStarting())
        assertEquals(0.0, WWGlobals.gameStartedAt)
    }

    @Test
    fun bringingARunningGameToFrontIsNotAStart() {
        val platform = FakePlatform(gamePid = 1234L, inFront = false)
        val core = core(platform)
        assertFalse(core.ensureGameInFront())
        assertFalse(WWGlobals.gameStarting())
    }

    @Test
    fun processWatch() {
        // the game was already running when the engine started: not a start (BACK may close its menus)
        val platform = FakePlatform(gamePid = 1234L)
        core(platform)
        Thread.sleep(5_500) // first monitor pass
        assertFalse(WWGlobals.gameStarting(), "already running")

        // gone for a single check, then the same process again: still not a start
        platform.gamePid = null
        Thread.sleep(1_200)
        platform.gamePid = 1234L
        Thread.sleep(3_500)
        assertFalse(WWGlobals.gameStarting(), "one failed pidof")

        // a new process (restart after an update, crash): starting
        platform.gamePid = 5678L
        Thread.sleep(3_500)
        assertTrue(WWGlobals.gameStarting(), "new process")
    }

    private fun setLaunchOption(core: EngineCore, on: Boolean) {
        val r = core.handle("setGlobalConfig", kotlinx.serialization.json.buildJsonObject {
            put("option", kotlinx.serialization.json.JsonPrimitive(com.okww.engine.ww.WWGame.GAME_OPTION))
            put("key", kotlinx.serialization.json.JsonPrimitive(com.okww.engine.ww.WWGame.LAUNCH_GAME))
            put("value", kotlinx.serialization.json.JsonPrimitive(on))
        })
        assertEquals("null", (r as kotlinx.serialization.json.JsonObject)["error"].toString())
    }

    @Test
    fun launchOptionOffNeverLaunches() {
        val platform = FakePlatform(gamePid = null, inFront = false)
        val core = core(platform)
        setLaunchOption(core, false)
        assertFalse(core.ensureGameInFront())
        val task = core.executor.onetimeTasks.first()
        core.onGameInBackground(task)
        Thread.sleep(3_100)
        core.onGameInBackground(task)
        assertEquals(0, platform.launches)
    }

    @Test
    fun aGameThatDiedDuringATaskIsStartedAgain() {
        val platform = FakePlatform(gamePid = null, inFront = false)
        val core = core(platform)
        val task = core.executor.onetimeTasks.first()
        core.onGameInBackground(task) // first check without a process: could be a failed pidof
        assertEquals(0, platform.launches)
        Thread.sleep(3_100)
        core.onGameInBackground(task) // second one: gone
        assertEquals(1, platform.launches)
        assertTrue(WWGlobals.gameStarting())
    }

    @Test
    fun aGameInTheBackgroundIsLeftAlone() {
        // the user switched to another app: the game process lives on and is not starting
        val platform = FakePlatform(gamePid = 1234L, inFront = false)
        val core = core(platform)
        val task = core.executor.onetimeTasks.first()
        repeat(3) {
            core.onGameInBackground(task)
            Thread.sleep(3_100)
        }
        assertEquals(0, platform.launches)
    }

    @Test
    fun gameStartedAfterTheEngineIsAStart() {
        val platform = FakePlatform(gamePid = null)
        core(platform)
        Thread.sleep(5_500) // first monitor pass: no game
        platform.gamePid = 42L
        Thread.sleep(3_500)
        assertTrue(WWGlobals.gameStarting(), "game appeared while watched")
    }
}
