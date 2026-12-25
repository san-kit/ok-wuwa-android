package com.okww.engine.script

import com.okww.engine.core.Log
import java.io.File
import java.util.Locale
import kotlin.math.hypot
import kotlin.math.roundToLong

/** Loop wrapping of recorded code (the Record dialog of ok-script's Script page). */
enum class RecordLoop { NONE, TIMES, INFINITE;

    companion object {
        fun of(s: String?): RecordLoop = when (s?.lowercase()) {
            "times", "loop_times", "x" -> TIMES
            "infinite", "infinitely", "forever" -> INFINITE
            else -> NONE
        }
    }
}

/** An input device from `getevent -lp` with multi-touch position axes. */
data class InputDeviceInfo(
    val path: String, val name: String,
    val xMin: Int, val xMax: Int, val yMin: Int, val yMax: Int,
    val direct: Boolean,
)

/** One finger-down..all-fingers-up gesture in raw touchscreen coordinates; times in seconds (getevent clock). */
data class RawGesture(
    val t0: Double, val t1: Double,
    val x0: Int, val y0: Int, val x1: Int, val y1: Int,
    val pointers: Int,
)

/** A gesture in display-relative coordinates (0..1 of the current display = of the captured frame). */
data class Gesture(
    val t0: Double, val t1: Double,
    val fx0: Double, val fy0: Double, val fx1: Double, val fy1: Double,
    val pointers: Int = 1,
)

/** Pure parsing / conversion of `getevent` output into script code (unit-tested on the desktop). */
object GeteventParser {
    private val deviceLine = Regex("""^add device \d+:\s*(\S+)""")
    private val nameLine = Regex("""^\s*name:\s*"(.*)"""")
    private val absAxis = Regex("""(ABS_MT_POSITION_X|ABS_MT_POSITION_Y)\s*:\s*value\s*-?\d+,\s*min\s*(-?\d+),\s*max\s*(-?\d+)""")

    /** Devices with ABS_MT_POSITION_X/Y from `getevent -lp`. */
    fun parseDevices(text: String): List<InputDeviceInfo> {
        val out = ArrayList<InputDeviceInfo>()
        var path: String? = null
        var name = ""
        var xr: Pair<Int, Int>? = null
        var yr: Pair<Int, Int>? = null
        var direct = false
        fun flush() {
            val p = path ?: return
            val x = xr; val y = yr
            if (x != null && y != null) out += InputDeviceInfo(p, name, x.first, x.second, y.first, y.second, direct)
        }
        for (line in text.lineSequence()) {
            deviceLine.find(line)?.let {
                flush()
                path = it.groupValues[1]; name = ""; xr = null; yr = null; direct = false
                return@let
            } ?: run {
                nameLine.find(line)?.let { name = it.groupValues[1] }
                absAxis.find(line)?.let {
                    val r = it.groupValues[2].toInt() to it.groupValues[3].toInt()
                    if (it.groupValues[1].endsWith("X")) xr = r else yr = r
                }
                if (line.contains("INPUT_PROP_DIRECT")) direct = true
            }
        }
        flush()
        return out
    }

    /** The touchscreen: a direct-input device with MT axes, ignoring virtual/uinput injectors when possible. */
    fun pickTouchscreen(devices: List<InputDeviceInfo>): InputDeviceInfo? {
        val real = devices.filter { d -> listOf("uinput", "virtual", "okww").none { d.name.contains(it, ignoreCase = true) } }
        return (real.firstOrNull { it.direct } ?: real.firstOrNull() ?: devices.firstOrNull { it.direct } ?: devices.firstOrNull())
    }

    private val eventLine = Regex("""^\[\s*(\d+)\.(\d+)\]\s+(?:(/dev/\S+):\s+)?(\S+)\s+(\S+)\s+(\S+)""")

    private fun value(v: String): Int? = when (v) {
        "DOWN" -> 1
        "UP" -> 0
        else -> v.toLongOrNull(16)?.toInt() // 32-bit hex, ffffffff = -1
    }

    private class Slot {
        var id = -1
        var x: Int? = null
        var y: Int? = null
        val active get() = id != -1 && x != null && y != null
    }

    /**
     * Gestures from `getevent -lt [device]` lines (multi-touch protocol B with slots; protocol A / BTN_TOUCH only
     * devices are handled too). A gesture starts when the first finger touches and ends when the last one lifts;
     * its positions are those of the first finger. Lines of other devices are ignored when [device] is set.
     */
    fun parseGestures(lines: Sequence<String>, device: String? = null): List<RawGesture> {
        val out = ArrayList<RawGesture>()
        val slots = HashMap<Int, Slot>()
        var slot = 0
        var btnTouch: Boolean? = null
        var usesTrackingId = false
        // protocol A: positions collected per SYN_MT_REPORT
        val mtA = ArrayList<Pair<Int, Int>>()
        var aX: Int? = null
        var aY: Int? = null
        var protocolA = false

        var active = false
        var primary = -1
        var t0 = 0.0
        var x0 = 0; var y0 = 0; var x1 = 0; var y1 = 0
        var maxPointers = 0

        fun slotOf(i: Int) = slots.getOrPut(i) { Slot() }

        for (raw in lines) {
            val m = eventLine.find(raw.trim()) ?: continue
            val dev = m.groupValues[3]
            if (device != null && dev.isNotEmpty() && dev != device) continue
            val time = "${m.groupValues[1]}.${m.groupValues[2]}".toDouble()
            val type = m.groupValues[4]
            val code = m.groupValues[5]
            val v = value(m.groupValues[6]) ?: continue
            when (type) {
                "EV_ABS" -> when (code) {
                    "ABS_MT_SLOT" -> slot = v
                    "ABS_MT_TRACKING_ID" -> {
                        usesTrackingId = true
                        val s = slotOf(slot)
                        if (v == -1) s.id = -1 else {
                            if (s.id == -1) { s.x = null; s.y = null }
                            s.id = v
                        }
                    }
                    "ABS_MT_POSITION_X" -> if (protocolA) aX = v else slotOf(slot).x = v
                    "ABS_MT_POSITION_Y" -> if (protocolA) aY = v else slotOf(slot).y = v
                }
                "EV_KEY" -> if (code == "BTN_TOUCH") btnTouch = v == 1
                "EV_SYN" -> when (code) {
                    "SYN_MT_REPORT" -> {
                        protocolA = true
                        // move positions written before we knew it was protocol A
                        if (aX == null) aX = slotOf(0).x
                        if (aY == null) aY = slotOf(0).y
                        val x = aX; val y = aY
                        if (x != null && y != null) mtA += x to y
                        aX = null; aY = null
                        slots.clear()
                    }
                    "SYN_REPORT" -> {
                        // current contacts: (key, x, y)
                        val contacts: List<Triple<Int, Int, Int>> = when {
                            protocolA -> mtA.mapIndexed { i, p -> Triple(i, p.first, p.second) }
                            usesTrackingId -> slots.entries.filter { it.value.active }.sortedBy { it.key }
                                .map { Triple(it.key, it.value.x!!, it.value.y!!) }
                            // no tracking ids: BTN_TOUCH decides
                            btnTouch == true -> slotOf(0).let { s ->
                                val x = s.x; val y = s.y
                                if (x != null && y != null) listOf(Triple(0, x, y)) else emptyList()
                            }
                            else -> emptyList()
                        }.let { if (btnTouch == false) emptyList() else it }
                        if (protocolA) mtA.clear()
                        if (!active && contacts.isNotEmpty()) {
                            val c = contacts.first()
                            active = true; primary = c.first; t0 = time
                            x0 = c.second; y0 = c.third; x1 = x0; y1 = y0
                            maxPointers = contacts.size
                        } else if (active && contacts.isNotEmpty()) {
                            contacts.firstOrNull { it.first == primary }?.let { x1 = it.second; y1 = it.third }
                            maxPointers = maxOf(maxPointers, contacts.size)
                        } else if (active) {
                            out += RawGesture(t0, time, x0, y0, x1, y1, maxPointers)
                            active = false; primary = -1
                        }
                        if (btnTouch == false) btnTouch = null
                    }
                }
            }
        }
        return out
    }

    /**
     * Raw panel coordinates (natural orientation) -> 0..1 of the display in its current [rotation]
     * (Surface.ROTATION_0..270), like InputReader's rotateAndScale.
     */
    fun toDisplayFraction(x: Int, y: Int, dev: InputDeviceInfo, rotation: Int): Pair<Double, Double> {
        val nx = ((x - dev.xMin).toDouble() / (dev.xMax - dev.xMin + 1)).coerceIn(0.0, 1.0)
        val ny = ((y - dev.yMin).toDouble() / (dev.yMax - dev.yMin + 1)).coerceIn(0.0, 1.0)
        return when (rotation and 3) {
            0 -> nx to ny
            1 -> ny to 1 - nx
            2 -> 1 - nx to 1 - ny
            else -> 1 - ny to nx
        }
    }

    fun toGesture(g: RawGesture, dev: InputDeviceInfo, rotation: Int): Gesture {
        val (a, b) = toDisplayFraction(g.x0, g.y0, dev, rotation)
        val (c, d) = toDisplayFraction(g.x1, g.y1, dev, rotation)
        return Gesture(g.t0, g.t1, a, b, c, d, g.pointers)
    }

    private fun f4(v: Double) = String.format(Locale.US, "%.4f", v).trimEnd('0').let { if (it.endsWith(".")) it + "0" else it }
    private fun f1(v: Double) = String.format(Locale.US, "%.1f", v)
    private fun f2(v: Double) = String.format(Locale.US, "%.2f", v)

    /** Seconds rounded to 0.1. */
    fun roundSleep(seconds: Double): Double = (seconds * 10).roundToLong() / 10.0

    /**
     * Script code for [gestures]: `sleep(dt)` between gestures (0.1 s steps), `click(fx, fy)` for taps,
     * `long_press(fx, fy, s)` for held taps and `swipe(...)` for moves longer than [moveThreshold] (display fraction).
     */
    fun generateCode(
        gestures: List<Gesture>, loop: RecordLoop = RecordLoop.NONE, times: Int = 1,
        moveThreshold: Double = 0.03, longPress: Double = 0.6,
    ): String {
        val lines = ArrayList<String>()
        var prevEnd: Double? = null
        for (g in gestures) {
            prevEnd?.let { val dt = roundSleep(g.t0 - it); if (dt > 0) lines += "sleep(${f1(dt)})" }
            val held = g.t1 - g.t0
            val moved = hypot(g.fx1 - g.fx0, g.fy1 - g.fy0)
            lines += when {
                moved > moveThreshold ->
                    "swipe(${f4(g.fx0)}, ${f4(g.fy0)}, ${f4(g.fx1)}, ${f4(g.fy1)}, ${f2(held.coerceAtLeast(0.05))})"
                held >= longPress -> "long_press(${f4(g.fx0)}, ${f4(g.fy0)}, ${f1(roundSleep(held).coerceAtLeast(0.1))})"
                else -> "click(${f4(g.fx0)}, ${f4(g.fy0)})"
            } + if (g.pointers > 1) " // recorded with ${g.pointers} fingers, only the first is replayed" else ""
            prevEnd = g.t1
        }
        if (lines.isEmpty()) lines += "// nothing was recorded"
        return when (loop) {
            RecordLoop.NONE -> lines.joinToString("\n")
            RecordLoop.TIMES -> "for (var i = 0; i < ${times.coerceAtLeast(1)}; i++) {\n" + lines.joinToString("\n") { "    $it" } + "\n}"
            RecordLoop.INFINITE -> "while (true) {\n" + lines.joinToString("\n") { "    $it" } + "\n}"
        }
    }

    /** Sample of the recording context at a time (game in front, rotation). */
    data class Sample(val monoSec: Double, val epochSec: Double, val inFront: Boolean, val rotation: Int)

    /**
     * The sample in effect at gesture time [t] (getevent clock: CLOCK_MONOTONIC on Android, CLOCK_REALTIME on some
     * kernels; told apart by magnitude).
     */
    fun sampleAt(samples: List<Sample>, t: Double): Sample? {
        if (samples.isEmpty()) return null
        val realtime = t > 1e9
        return samples.lastOrNull { (if (realtime) it.epochSec else it.monoSec) <= t } ?: samples.first()
    }
}

/**
 * Records touches on the real touchscreen with `getevent -lt` (the engine runs as root) while the game is in the
 * foreground, and turns them into script code on [stop].
 */
class TouchRecorder(
    private val inFront: () -> Boolean,
    private val rotation: () -> Int,
) {
    private val tag = "Record"
    private var process: Process? = null
    private var reader: Thread? = null
    private var sampler: Thread? = null
    private val lines = ArrayList<String>()
    private val samples = ArrayList<GeteventParser.Sample>()
    private var device: InputDeviceInfo? = null
    @Volatile
    private var stopSampling = false

    val recording: Boolean get() = synchronized(this) { process != null }

    private fun getevent(): String = listOf("/system/bin/getevent", "/system/xbin/getevent").firstOrNull { File(it).exists() } ?: "getevent"

    @Synchronized
    fun start(): InputDeviceInfo {
        if (process != null) throw IllegalStateException("already recording")
        val list = ProcessBuilder(getevent(), "-lp").redirectErrorStream(true).start().let { p ->
            val text = p.inputStream.bufferedReader().use { it.readText() }
            p.waitFor()
            text
        }
        val dev = GeteventParser.pickTouchscreen(GeteventParser.parseDevices(list))
            ?: throw IllegalStateException("no touchscreen found in getevent -lp")
        synchronized(lines) { lines.clear() }
        synchronized(samples) { samples.clear() }
        val p = ProcessBuilder(getevent(), "-lt", dev.path).redirectErrorStream(true).start()
        process = p
        device = dev
        stopSampling = false
        reader = Thread({
            try {
                p.inputStream.bufferedReader().forEachLine { l ->
                    synchronized(lines) { if (lines.size < 500_000) lines += l }
                }
            } catch (_: Throwable) {
            }
        }, "record-getevent").apply { isDaemon = true; start() }
        sampler = Thread({
            while (!stopSampling) {
                val front = try {
                    inFront()
                } catch (_: Throwable) {
                    true
                }
                val rot = try {
                    rotation()
                } catch (_: Throwable) {
                    0
                }
                synchronized(samples) { samples += GeteventParser.Sample(System.nanoTime() / 1e9, System.currentTimeMillis() / 1000.0, front, rot) }
                try {
                    Thread.sleep(300)
                } catch (_: InterruptedException) {
                    break
                }
            }
        }, "record-sampler").apply { isDaemon = true; start() }
        Log.i(tag, "recording touches on ${dev.path} (${dev.name}) x ${dev.xMin}..${dev.xMax} y ${dev.yMin}..${dev.yMax}")
        return dev
    }

    /** Stops recording; returns the generated code and the number of gestures kept. */
    @Synchronized
    fun stop(loop: RecordLoop, times: Int): Pair<String, Int> {
        val p = process ?: throw IllegalStateException("not recording")
        stopSampling = true
        p.destroy()
        reader?.join(1500)
        sampler?.interrupt()
        sampler?.join(1500)
        process = null
        val dev = device!!
        val raw = GeteventParser.parseGestures(synchronized(lines) { lines.toList() }.asSequence(), dev.path)
        val s = synchronized(samples) { samples.toList() }
        val kept = raw.mapNotNull { g ->
            val at = GeteventParser.sampleAt(s, g.t0)
            if (at != null && !at.inFront) null
            else GeteventParser.toGesture(g, dev, at?.rotation ?: rotation())
        }
        Log.i(tag, "recorded ${raw.size} gestures, ${kept.size} while the game was in front")
        return GeteventParser.generateCode(kept, loop, times) to kept.size
    }

    @Synchronized
    fun cancel() {
        stopSampling = true
        process?.destroy()
        process = null
    }
}
