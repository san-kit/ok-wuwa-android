package com.okww.engine.script

import com.okww.engine.core.FeatureSet
import com.okww.engine.task.CaptureSource
import com.okww.engine.task.EngineHost
import com.okww.engine.task.GlobalConfig
import com.okww.engine.task.Interaction
import com.okww.engine.task.TaskExecutor
import com.okww.engine.ww.WWGame
import org.opencv.core.CvType
import org.opencv.core.Mat
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ScriptTest {
    // ------------------------------------------------------------------ header / ids / source editing

    @Test
    fun headerParsing() {
        val src = """
            |// name: Daily Clicks
            |// description: Clicks things: twice
            |//   other comment
            |
            |function run() {}
            |// name: ignored
            """.trimMargin()
        assertEquals(ScriptHeader("Daily Clicks", "Clicks things: twice"), ScriptSource.parseHeader(src, "a.js"))
        assertEquals(ScriptHeader("my_task", ""), ScriptSource.parseHeader("function run() {}\n// name: late", "my_task.js"))
        assertEquals(ScriptHeader("x", ""), ScriptSource.parseHeader("\uFEFF// name:   \nrun()", "x.js"))
        assertEquals("Ünïcode", ScriptSource.parseHeader("//name:Ünïcode", "u.js").name)
    }

    @Test
    fun taskIdsAreStableAndUnique() {
        assertEquals("Script_my_task", ScriptSource.taskId("my_task.js"))
        val a = ScriptSource.taskId("a b.js")
        val b = ScriptSource.taskId("a_b.js")
        assertNotEquals(a, b)
        assertEquals(a, ScriptSource.taskId("a b.js"))
        assertTrue(a.startsWith("Script_a_b_"))
        assertTrue(Regex("Script_[A-Za-z0-9_]+").matches(ScriptSource.taskId("日常.js")))
        assertEquals("t.js", ScriptSource.validateFileName("t"))
        assertEquals("t.js", ScriptSource.validateFileName(" t.JS "))
        for (bad in listOf("../x", "a/b", ".hidden", "", "  ")) {
            assertTrue(runCatching { ScriptSource.validateFileName(bad) }.isFailure, bad)
        }
    }

    @Test
    fun replaceRunBody() {
        val src = """
            |// name: T
            |var s = "function run() { not this }"
            |/* function run() {} */
            |function helper() { return '}' }
            |function run() {
            |    if (x) { y('}') } // }
            |    old()
            |}
            |function after() {}
            |""".trimMargin()
        val out = ScriptSource.replaceRunBody(src, "click(0.1, 0.2)\nsleep(0.5)")
        assertEquals(
            """
            |// name: T
            |var s = "function run() { not this }"
            |/* function run() {} */
            |function helper() { return '}' }
            |function run() {
            |    click(0.1, 0.2)
            |    sleep(0.5)
            |}
            |function after() {}
            |""".trimMargin(), out
        )
        assertEquals("// name: T\n\nfunction run() {\n    click(1, 2)\n}\n", ScriptSource.replaceRunBody("// name: T\n", "click(1, 2)"))
        assertTrue(ScriptSource.withName(ScriptSource.newTaskTemplate("A"), "A Copy").startsWith("// name: A Copy\n"))
        assertNull(JsRuntime.compileCheck(ScriptSource.newTaskTemplate("It's"), "t.js"))
    }

    // ------------------------------------------------------------------ compile errors

    @Test
    fun compileErrorsHaveLineNumbers() {
        assertNull(JsRuntime.compileCheck("function run() { click(0.5, 0.5); let a = [1, 2].map(x => x * 2) }", "ok.js"))
        val e = JsRuntime.compileCheck("// name: Bad\nfunction run() {\n    click(0.5, 0.5\n}\n", "bad.js")
        assertNotNull(e)
        assertTrue(e.line in 3..4, "line ${e.line}")
        assertTrue(e.toString().startsWith("Line ${e.line}: "), e.toString())
    }

    // ------------------------------------------------------------------ recording

    private val deviceList = """
        |add device 1: /dev/input/event5
        |  name:     "uinput-goodix"
        |  events:
        |    ABS (0003): ABS_MT_POSITION_X     : value 0, min 0, max 1000, fuzz 0, flat 0, resolution 0
        |                ABS_MT_POSITION_Y     : value 0, min 0, max 1000, fuzz 0, flat 0, resolution 0
        |  input props:
        |    INPUT_PROP_DIRECT
        |add device 2: /dev/input/event2
        |  name:     "gpio-keys"
        |  events:
        |    KEY (0001): KEY_VOLUMEDOWN        KEY_VOLUMEUP
        |  input props:
        |    <none>
        |add device 3: /dev/input/event3
        |  name:     "fts_ts"
        |  events:
        |    KEY (0001): BTN_TOOL_FINGER       BTN_TOUCH
        |    ABS (0003): ABS_MT_SLOT           : value 0, min 0, max 9, fuzz 0, flat 0, resolution 0
        |                ABS_MT_TOUCH_MAJOR    : value 0, min 0, max 255, fuzz 0, flat 0, resolution 0
        |                ABS_MT_POSITION_X     : value 0, min 0, max 1439, fuzz 0, flat 0, resolution 0
        |                ABS_MT_POSITION_Y     : value 0, min 0, max 3167, fuzz 0, flat 0, resolution 0
        |                ABS_MT_TRACKING_ID    : value 0, min 0, max 65535, fuzz 0, flat 0, resolution 0
        |  input props:
        |    INPUT_PROP_DIRECT
        |""".trimMargin()

    /** A tap, a swipe (with a second finger joining) and a long press, protocol B, as `getevent -lt` prints them. */
    private val events = """
        |[   75612.100000] /dev/input/event3: EV_ABS       ABS_MT_TRACKING_ID   00000c5b
        |[   75612.100000] /dev/input/event3: EV_KEY       BTN_TOUCH            DOWN
        |[   75612.100000] /dev/input/event3: EV_ABS       ABS_MT_POSITION_X    000002d0
        |[   75612.100000] /dev/input/event3: EV_ABS       ABS_MT_POSITION_Y    00000630
        |[   75612.100000] /dev/input/event3: EV_SYN       SYN_REPORT           00000000
        |[   75612.150000] /dev/input/event3: EV_ABS       ABS_MT_POSITION_X    000002d2
        |[   75612.150000] /dev/input/event3: EV_SYN       SYN_REPORT           00000000
        |[   75612.180000] /dev/input/event3: EV_ABS       ABS_MT_TRACKING_ID   ffffffff
        |[   75612.180000] /dev/input/event3: EV_KEY       BTN_TOUCH            UP
        |[   75612.180000] /dev/input/event3: EV_SYN       SYN_REPORT           00000000
        |[   75612.200000] /dev/input/event2: EV_KEY       KEY_VOLUMEDOWN       DOWN
        |[   75613.480000] /dev/input/event3: EV_ABS       ABS_MT_TRACKING_ID   00000c5c
        |[   75613.480000] /dev/input/event3: EV_KEY       BTN_TOUCH            DOWN
        |[   75613.480000] /dev/input/event3: EV_ABS       ABS_MT_POSITION_X    00000168
        |[   75613.480000] /dev/input/event3: EV_ABS       ABS_MT_POSITION_Y    000002f8
        |[   75613.480000] /dev/input/event3: EV_SYN       SYN_REPORT           00000000
        |[   75613.500000] /dev/input/event3: EV_ABS       ABS_MT_SLOT          00000001
        |[   75613.500000] /dev/input/event3: EV_ABS       ABS_MT_TRACKING_ID   00000c5d
        |[   75613.500000] /dev/input/event3: EV_ABS       ABS_MT_POSITION_X    00000050
        |[   75613.500000] /dev/input/event3: EV_ABS       ABS_MT_POSITION_Y    00000050
        |[   75613.500000] /dev/input/event3: EV_SYN       SYN_REPORT           00000000
        |[   75613.550000] /dev/input/event3: EV_ABS       ABS_MT_TRACKING_ID   ffffffff
        |[   75613.550000] /dev/input/event3: EV_ABS       ABS_MT_SLOT          00000000
        |[   75613.550000] /dev/input/event3: EV_ABS       ABS_MT_POSITION_Y    00000960
        |[   75613.550000] /dev/input/event3: EV_SYN       SYN_REPORT           00000000
        |[   75613.730000] /dev/input/event3: EV_ABS       ABS_MT_POSITION_Y    00000960
        |[   75613.730000] /dev/input/event3: EV_ABS       ABS_MT_TRACKING_ID   ffffffff
        |[   75613.730000] /dev/input/event3: EV_KEY       BTN_TOUCH            UP
        |[   75613.730000] /dev/input/event3: EV_SYN       SYN_REPORT           00000000
        |[   75615.000000] EV_ABS       ABS_MT_TRACKING_ID   00000c5e
        |[   75615.000000] EV_KEY       BTN_TOUCH            DOWN
        |[   75615.000000] EV_ABS       ABS_MT_POSITION_X    000002d0
        |[   75615.000000] EV_ABS       ABS_MT_POSITION_Y    00000630
        |[   75615.000000] EV_SYN       SYN_REPORT           00000000
        |[   75616.020000] EV_ABS       ABS_MT_TRACKING_ID   ffffffff
        |[   75616.020000] EV_KEY       BTN_TOUCH            UP
        |[   75616.020000] EV_SYN       SYN_REPORT           00000000
        |""".trimMargin()

    @Test
    fun devicesFromGeteventLp() {
        val devs = GeteventParser.parseDevices(deviceList)
        assertEquals(listOf("/dev/input/event5", "/dev/input/event3"), devs.map { it.path })
        val ts = GeteventParser.pickTouchscreen(devs)!!
        assertEquals(InputDeviceInfo("/dev/input/event3", "fts_ts", 0, 1439, 0, 3167, true), ts)
    }

    @Test
    fun coordinateConversionFollowsRotation() {
        val dev = InputDeviceInfo("/dev/input/event3", "ts", 0, 999, 0, 1999, true)
        // natural portrait 1000x2000; touch at (250, 500) = (0.25, 0.25) of the panel
        assertEquals(0.25 to 0.25, GeteventParser.toDisplayFraction(250, 500, dev, 0))
        assertEquals(0.25 to 0.75, GeteventParser.toDisplayFraction(250, 500, dev, 1)) // landscape, rotated left
        assertEquals(0.75 to 0.75, GeteventParser.toDisplayFraction(250, 500, dev, 2))
        assertEquals(0.75 to 0.25, GeteventParser.toDisplayFraction(250, 500, dev, 3))
        // out-of-range values are clamped
        assertEquals(1.0 to 0.0, GeteventParser.toDisplayFraction(5000, -3, dev, 0))
    }

    @Test
    fun geteventToCode() {
        val dev = GeteventParser.pickTouchscreen(GeteventParser.parseDevices(deviceList))!!
        val raw = GeteventParser.parseGestures(events.lineSequence(), dev.path)
        assertEquals(3, raw.size)
        assertEquals(RawGesture(75612.1, 75612.18, 0x2d0, 0x630, 0x2d2, 0x630, 1), raw[0])
        assertEquals(2, raw[1].pointers)
        assertEquals(0x960, raw[1].y1)
        assertEquals(0x168, raw[1].x1)
        val gestures = raw.map { GeteventParser.toGesture(it, dev, 1) }
        // landscape (ROTATION_90): display x = raw y, display y = 1 - raw x
        assertEquals(0x630 / 3168.0, gestures[0].fx0, 1e-9)
        assertEquals(1 - 0x2d0 / 1440.0, gestures[0].fy0, 1e-9)
        val code = GeteventParser.generateCode(gestures)
        assertEquals(
            listOf(
                "click(0.5, 0.5)",
                "sleep(1.3)",
                "swipe(0.2399, 0.75, 0.7576, 0.75, 0.25) // recorded with 2 fingers, only the first is replayed",
                "sleep(1.3)",
                "long_press(0.5, 0.5, 1.0)",
            ),
            code.lines(),
        )
        assertNull(JsRuntime.compileCheck("function run() {\n$code\n}", "rec.js"))
        val times = GeteventParser.generateCode(gestures.take(1), RecordLoop.TIMES, 3)
        assertEquals("for (var i = 0; i < 3; i++) {\n    click(0.5, 0.5)\n}", times)
        assertEquals("while (true) {\n    click(0.5, 0.5)\n}", GeteventParser.generateCode(gestures.take(1), RecordLoop.INFINITE))
        assertEquals(RecordLoop.TIMES, RecordLoop.of("times"))
        assertEquals(RecordLoop.NONE, RecordLoop.of(null))
    }

    @Test
    fun gesturesOutsideTheGameAreDropped() {
        val samples = listOf(
            GeteventParser.Sample(75611.0, 1.7e9, false, 1),
            GeteventParser.Sample(75612.0, 1.7e9 + 1, true, 1),
            GeteventParser.Sample(75615.5, 1.7e9 + 4.5, false, 1),
        )
        assertEquals(false, GeteventParser.sampleAt(samples, 75611.5)!!.inFront)
        assertEquals(true, GeteventParser.sampleAt(samples, 75613.4)!!.inFront)
        assertEquals(false, GeteventParser.sampleAt(samples, 75616.0)!!.inFront)
        assertEquals(true, GeteventParser.sampleAt(samples, 1.7e9 + 2)!!.inFront) // CLOCK_REALTIME timestamps
        assertNull(GeteventParser.sampleAt(emptyList(), 1.0))
    }

    @Test
    fun protocolAGestures() {
        val a = """
            |[  10.000000] EV_ABS       ABS_MT_POSITION_X    00000064
            |[  10.000000] EV_ABS       ABS_MT_POSITION_Y    000000c8
            |[  10.000000] EV_SYN       SYN_MT_REPORT        00000000
            |[  10.000000] EV_SYN       SYN_REPORT           00000000
            |[  10.100000] EV_SYN       SYN_MT_REPORT        00000000
            |[  10.100000] EV_SYN       SYN_REPORT           00000000
            |""".trimMargin()
        assertEquals(listOf(RawGesture(10.0, 10.1, 100, 200, 100, 200, 1)), GeteventParser.parseGestures(a.lineSequence()))
    }

    // ------------------------------------------------------------------ running scripts

    private class FrameCapture : CaptureSource {
        override fun nextFrame(afterNanos: Long, timeoutMs: Long): Mat = Mat.zeros(900, 1600, CvType.CV_8UC3)
    }

    private class RecordingInteraction : Interaction {
        val actions = CopyOnWriteArrayList<String>()
        override fun click(x: Int, y: Int, downTime: Double, key: String) { actions += "click $x $y" }
        override fun mouseDown(x: Int, y: Int, key: String) { actions += "down $x $y" }
        override fun mouseUp(key: String) { actions += "up" }
        override fun swipe(fromX: Int, fromY: Int, toX: Int, toY: Int, durationMs: Int, settleTime: Double) {
            actions += "swipe $fromX $fromY $toX $toY $durationMs"
        }
        override fun scroll(x: Int, y: Int, count: Int) {}
        override fun sendKey(key: String, downTime: Double) { actions += "key $key" }
        override fun sendKeyDown(key: String) {}
        override fun sendKeyUp(key: String) {}
        override fun back() { actions += "back" }
        override fun releaseAll() {}
        override fun setFrameSize(width: Int, height: Int) {}
    }

    private val dirs = ArrayList<File>()
    private val executors = ArrayList<TaskExecutor>()

    @AfterTest
    fun cleanup() {
        executors.forEach { it.stop() }
        dirs.forEach { it.deleteRecursively() }
    }

    private fun setup(
        host: EngineHost = object : EngineHost {},
        screenshots: ((File) -> File)? = null,
    ): Triple<TaskExecutor, RecordingInteraction, ScriptManager> {
        nu.pattern.OpenCV.loadLocally()
        val dir = Files.createTempDirectory("okww-scripts").toFile().also { dirs += it }
        val global = GlobalConfig(File(dir, "configs"))
        for (o in WWGame.globalOptions()) global.register(o)
        val interaction = RecordingInteraction()
        val executor = TaskExecutor(
            FrameCapture(), interaction, FeatureSet(emptyList()), { null }, { null }, global, File(dir, "configs"),
            screenshots?.invoke(dir), host,
        ).also { executors += it }
        executor.registerTasks(emptyList(), emptyList())
        executor.startThread()
        return Triple(executor, interaction, ScriptManager(File(dir, "ok_tasks"), executor))
    }

    private fun waitDone(t: ScriptTask, ms: Long = 10_000) {
        val end = System.currentTimeMillis() + ms
        Thread.sleep(50)
        while ((t.enabled || t.running) && System.currentTimeMillis() < end) Thread.sleep(20)
        assertFalse(t.enabled || t.running, "${t.taskId} still running")
    }

    @Test
    fun saveRunReloadDelete() {
        val (executor, interaction, scripts) = setup()
        val src = """
            |// name: Clicker
            |// description: test
            |var calls = 0
            |function run() {
            |    click(0.5, 0.25)
            |    click(100, 200, 0.01)
            |    swipe(0, 0.5, 1, 0.5, 0.2)
            |    send_key('esc')
            |    info_set('Size', width + 'x' + height)
            |    info_set('Count', 3)
            |    var boxes = ocr(0, 0, 1, 1)
            |    var missing = 'found'
            |    try { find_one('nothing') } catch (e) { missing = e.message }
            |    info_set('Boxes', boxes.length + ':' + missing)
            |    var b = box_of_screen(0.5, 0.5, 1, 1)
            |    click_box(b)
            |    log_info('done ' + b.x)
            |}
            |""".trimMargin()
        val r = scripts.save("clicker", src)
        assertEquals(ScriptManager.SaveResult.Saved("clicker.js", "Script_clicker"), r)
        val task = executor.onetimeTasks.single() as ScriptTask
        assertEquals("Clicker", task.name)
        assertEquals("Custom Tasks", task.groupName)
        assertEquals("Script_clicker", task.config.name)
        task.start()
        waitDone(task)
        assertNull(task.info["Error"], "error ${task.info["Error"]}")
        assertEquals("1600x900", task.info["Size"])
        assertEquals(3L, task.info["Count"])
        assertTrue(task.info["Boxes"].toString().startsWith("0:find_one: FeatureSet: nothing not found"), task.info["Boxes"].toString())
        assertEquals("done 800", task.info["Log"])
        assertEquals(listOf("click 800 225", "click 100 200", "swipe 0 450 1600 450 200", "click 1200 675"), interaction.actions.filter { !it.startsWith("key") && !it.startsWith("back") })
        assertTrue(interaction.actions.any { it == "key esc" || it == "back" }, interaction.actions.toString())

        // a syntax error is rejected and nothing is written
        val bad = scripts.save("clicker", "function run() {\n  click(\n}")
        assertTrue(bad is ScriptManager.SaveResult.Invalid)
        assertEquals(src, scripts.read("clicker.js"))
        // header edits are picked up without a new task object
        scripts.save("clicker.js", src.replace("Clicker", "Clicker 2"))
        assertEquals("Clicker 2", (executor.onetimeTasks.single() as ScriptTask).name)
        assertTrue(executor.onetimeTasks.single() === task)
        // create refuses to overwrite
        assertTrue(runCatching { scripts.save("clicker", src, create = true) }.isFailure)
        // files added on disk are found by reload
        File(scripts.dir, "other.js").writeText("// name: Other\nfunction run() {}")
        scripts.reload()
        assertEquals(listOf("Script_clicker", "Script_other"), scripts.list().map { it.taskId })
        scripts.delete("clicker.js")
        assertEquals(listOf("Script_other"), executor.onetimeTasks.map { it.taskId })
        assertFalse(File(scripts.dir, "clicker.js").exists())
    }

    /** ok-script log_* / notification: tray flags, images for the providers, log/ and notification/ screenshots. */
    @Test
    fun logAndNotificationImages() {
        data class N(val title: String, val message: String, val error: Boolean, val tray: Boolean, val images: Int)
        val sent = CopyOnWriteArrayList<N>()
        val host = object : EngineHost {
            override fun notify(title: String, message: String, error: Boolean, tray: Boolean, images: List<Mat>) {
                assertTrue(images.all { !it.empty() }, "images are valid during the call")
                sent += N(title, message, error, tray, images.size)
            }
        }
        var shots: File? = null
        val (executor, _, scripts) = setup(host) { dir -> File(dir, "screenshots").also { shots = it } }
        scripts.save("logs", """
            |// name: Logs
            |function run() {
            |    next_frame()
            |    log_error('boom')
            |    log_info('hello', true, null, true)
            |    log_warning('careful', {screenshot: true})
            |    notification('short one')
            |}
            |""".trimMargin())
        val task = executor.onetimeTasks.single() as ScriptTask
        task.start()
        waitDone(task)
        assertEquals(
            listOf(
                N("Logs", "hello", error = false, tray = true, images = 1),
                N("Logs", "short one", error = false, tray = false, images = 0),
                N("Logs", "Task completed", error = false, tray = true, images = 0),
            ),
            sent.toList(),
        )
        // screenshots are written asynchronously
        val end = System.currentTimeMillis() + 5_000
        fun names() = shots!!.walkTopDown().filter { it.isFile }.map { it.relativeTo(shots!!).path.substringBefore('/') + "/" + it.name.substringAfter('_').substringAfter('_') }.sorted().toList()
        while (names().size < 3 && System.currentTimeMillis() < end) Thread.sleep(50)
        assertEquals(
            listOf("log/log_1_original.png", "log/log_1_original.png", "notification/notification_1_original.png"),
            names(),
        )
    }

    @Test
    fun runtimeErrorsReportFileAndLine() {
        val (executor, _, scripts) = setup()
        scripts.save("err.js", "// name: Err\nfunction run() {\n    log_info('a')\n    undefinedFunction()\n}\n")
        val t = executor.onetimeTasks.single() as ScriptTask
        t.start(); waitDone(t)
        val err = t.info["Error"]?.toString() ?: ""
        assertTrue(err.startsWith("err.js:4: "), err)

        // an API error (bad argument) is a JS error at the calling line, catchable
        scripts.save("api.js", "function run() {\n  try { click_box(null) } catch (e) { info_set('Caught', String(e.message)) }\n  click_box(null)\n}")
        val t2 = executor.onetimeTasks.first { it.taskId == "Script_api" } as ScriptTask
        t2.start(); waitDone(t2)
        assertTrue(t2.info["Caught"].toString().contains("click_box"), t2.info.toString())
        assertTrue(t2.info["Error"].toString().startsWith("api.js:3: "), t2.info.toString())

        // a JS throw
        scripts.save("throw.js", "function run() {\n\n  throw new Error('boom')\n}")
        val t3 = executor.onetimeTasks.first { it.taskId == "Script_throw" } as ScriptTask
        t3.start(); waitDone(t3)
        assertEquals("throw.js:3: Error: boom", t3.info["Error"])
        // the file compiles at load but run() returning false is a failed result
        assertEquals(null, JsRuntime.compileCheck("function run() { return false }", "f.js"))
    }

    @Test
    fun stopEndsLoopsAndCannotBeCaught() {
        val (executor, interaction, scripts) = setup()
        scripts.save("loop.js", "function run() {\n  while (true) { try { sleep(0.05); click(10, 10) } catch (e) { info_set('Swallowed', 1) } }\n}")
        scripts.save("busy.js", "function run() {\n  var i = 0\n  while (true) { i++ }\n}")
        // deleting / saving a running script is refused
        val loop = executor.onetimeTasks.first { it.taskId == "Script_loop" } as ScriptTask
        loop.start()
        val end = System.currentTimeMillis() + 5000
        while (interaction.actions.isEmpty() && System.currentTimeMillis() < end) Thread.sleep(20)
        assertTrue(loop.running)
        assertTrue(runCatching { scripts.delete("loop.js") }.isFailure)
        assertTrue(runCatching { scripts.save("loop.js", "function run() {}") }.isFailure)
        executor.stopCurrentTask()
        waitDone(loop, 3000)
        assertNull(loop.info["Swallowed"])
        assertNull(loop.info["Error"])

        val busy = executor.onetimeTasks.first { it.taskId == "Script_busy" } as ScriptTask
        busy.start()
        Thread.sleep(300)
        assertTrue(busy.running)
        executor.stopCurrentTask()
        waitDone(busy, 3000)
        assertNull(busy.info["Error"])
        // the other script is still there and can be deleted now
        scripts.delete("loop.js")
        assertEquals(listOf("Script_busy"), scripts.list().map { it.taskId })
    }
}
