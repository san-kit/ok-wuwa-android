package com.okww.engine.ww.task

import com.okww.engine.core.FeatureSet
import com.okww.engine.task.BaseTask
import com.okww.engine.task.CaptureSource
import com.okww.engine.task.EngineHost
import com.okww.engine.task.GlobalConfig
import com.okww.engine.task.Interaction
import com.okww.engine.task.TaskExecutor
import com.okww.engine.ww.WWGame
import com.okww.engine.ww.WWTasks
import org.opencv.core.Mat
import java.io.File
import java.nio.file.Files
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Constructs and attaches every ported one-time task and checks its default config / option types. */
class PortedTasksConfigTest {
    private class NoCapture : CaptureSource {
        override fun nextFrame(afterNanos: Long, timeoutMs: Long): Mat? = null
    }

    private class NoInteraction : Interaction {
        override fun click(x: Int, y: Int, downTime: Double, key: String) {}
        override fun mouseDown(x: Int, y: Int, key: String) {}
        override fun mouseUp(key: String) {}
        override fun swipe(fromX: Int, fromY: Int, toX: Int, toY: Int, durationMs: Int, settleTime: Double) {}
        override fun scroll(x: Int, y: Int, count: Int) {}
        override fun sendKey(key: String, downTime: Double) {}
        override fun sendKeyDown(key: String) {}
        override fun sendKeyUp(key: String) {}
        override fun back() {}
        override fun releaseAll() {}
        override fun setFrameSize(width: Int, height: Int) {}
    }

    private fun newExecutor(dir: File): TaskExecutor {
        val global = GlobalConfig(dir)
        for (o in WWGame.globalOptions()) global.register(o)
        return TaskExecutor(
            NoCapture(), NoInteraction(), FeatureSet(emptyList()), { null }, { null }, global, dir, null,
            object : EngineHost {},
        )
    }

    private fun attachAll(dir: File): TaskExecutor {
        val executor = newExecutor(dir)
        val (onetime, trigger) = WWTasks.create()
        executor.registerTasks(onetime, trigger)
        return executor
    }

    private val portedClasses: List<Class<out BaseTask>> = listOf(
        DailyTask::class.java, FarmEchoTask::class.java, NightmareNestTask::class.java,
        TacetTask::class.java, ForgeryTask::class.java, SimulationTask::class.java, MergeEchoTask::class.java,
        GardenTask::class.java,
    )

    @Test
    fun everyPortedTaskLoadsItsDefaultConfig() {
        val dir = Files.createTempDirectory("okww-config").toFile()
        try {
            val executor = attachAll(dir)
            for (cls in portedClasses) {
                val task = executor.getTaskByClass(cls)
                assertNotNull(task, "${cls.simpleName} is registered")
                assertEquals(task.defaultConfig.keys, task.config.keys(), "${cls.simpleName} keys")
                for ((k, def) in task.defaultConfig) {
                    val v = task.config[k]
                    assertEquals(def, v, "${cls.simpleName}.$k default")
                    if (def != null) assertTrue(def.javaClass.isInstance(v) || (def is List<*> && v is List<*>), "${cls.simpleName}.$k type")
                }
                for ((k, type) in task.configType) {
                    assertTrue(k in task.defaultConfig, "${cls.simpleName} config_type $k has a default")
                    val def = task.defaultConfig[k]
                    when (type.type) {
                        "drop_down" -> assertTrue(def in type.options, "${cls.simpleName}.$k default in options")
                        "multi_selection" -> assertTrue(type.options.containsAll(def as List<*>), "${cls.simpleName}.$k defaults in options")
                    }
                }
                for (k in task.configDescription.keys) assertTrue(k in task.defaultConfig, "${cls.simpleName} description $k has a default")
            }
            // A second executor reads the saved JSON back with the same types.
            val reloaded = attachAll(dir)
            for (cls in portedClasses) {
                val task = reloaded.getTaskByClass(cls)!!
                assertEquals(task.defaultConfig, task.config.snapshot(), "${cls.simpleName} reload")
            }
            // Registration order follows ok-ww config.py.
            val names = executor.onetimeTasks.map { it.javaClass.simpleName }
            val expected = listOfNotNull(
                "DailyTask", if (codesActive()) "RedeemCodeTask" else null, "FarmEchoTask", "NightmareNestTask",
                "TacetTask", "ForgeryTask", "SimulationTask", "MergeEchoTask", "GardenTask", "DiagnosisTask",
            )
            assertEquals(expected, names)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun specificDefaults() {
        val daily = DailyTask()
        assertEquals("Tacet Suppression", daily.defaultConfig["Which to Farm"])
        assertEquals(listOf(CHECK_WEEKLY_GARDEN), daily.defaultConfig[ADDITIONAL_TASKS])
        assertEquals(
            listOf("Tacet Suppression", "Forgery Challenge", "Simulation Challenge", "Cultivation Target"),
            daily.configType["Which to Farm"]!!.options
        )
        assertEquals(false, daily.defaultConfig["Exit After Task"])
        val farm = FarmEchoTask()
        assertEquals("No", farm.defaultConfig["Teleport to Boss"])
        assertEquals("80", farm.defaultConfig["Boss Level"])
        assertEquals(10000, farm.defaultConfig["Repeat Farm Count"])
        assertEquals("Walk", farm.defaultConfig["Echo Pickup Method"])
        assertEquals(1, TacetTask().defaultConfig["Which Tacet Suppression to Farm"])
        assertEquals(mapOf<String, Any?>("Which Forgery Challenge to Farm" to 1), ForgeryTask().defaultConfig.toMap())
        assertEquals(mapOf<String, Any?>("Material Selection" to "Shell Credit"), SimulationTask().defaultConfig.toMap())
        val nest = NightmareNestTask()
        assertEquals(true, nest.defaultConfig["_enabled"])
        assertEquals(listOf("Nightmare Purification", "Tacet Discord Nest"), nest.defaultConfig["Which to Farm"])
        assertEquals("multi_selection", nest.configType["Which to Farm"]!!.type)
        assertEquals(40, ForgeryTask().staminaOnce)
        assertEquals(60, TacetTask().staminaOnce)
        assertEquals(21, TacetTask().totalNumber)
        assertEquals(15, GardenTask().gardenFeatures.size)
        RedeemCodeTask() // constructs
    }

    @Test
    fun redeemCodesDatesAndRecord() {
        val expire = OffsetDateTime.of(2026, 12, 14, 0, 0, 0, 0, ZoneOffset.ofHours(8)).toInstant()
        assertTrue(codesActive(expire.minusSeconds(1)))
        assertFalse(codesActive(expire))
        assertFalse(codesActive(Instant.parse("2026-12-24T00:00:00Z")))
        assertFalse(waitBeforeCode(0))
        assertTrue(waitBeforeCode(1))
        val dir = Files.createTempDirectory("okww-redeem").toFile()
        try {
            val f = recordFile(dir)
            assertFalse(isRecorded("123456789", f))
            saveRecord("123456789", f)
            assertTrue(isRecorded("123456789", f))
            assertFalse(isRecorded("987654321", f))
            assertEquals(CODES.sorted(), loadRecords(f)["123456789"])
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun helpers() {
        assertEquals("a 3 b", "a {x} b".pyFormat("x" to 3))
        assertEquals("3", formatG(3.0))
        assertEquals("2.5", formatG(2.5))
        val q = EchoBoxMixin.quantityRegion(com.okww.engine.core.Box(100, 200, 130, 115))
        assertEquals(listOf(95, 322, 150, 39), listOf(q.x, q.y, q.width, q.height))
    }
}
