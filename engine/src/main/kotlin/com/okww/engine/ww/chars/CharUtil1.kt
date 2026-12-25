package com.okww.engine.ww.chars

import com.okww.engine.core.Box
import com.okww.engine.core.ColorRange
import com.okww.engine.core.ColorUtil
import com.okww.engine.core.ImageUtil
import com.okww.engine.core.Logger
import com.okww.engine.ww.combat.BaseCombatTask
import org.opencv.core.Core
import org.opencv.core.Mat
import java.lang.reflect.InvocationTargetException
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.sin

// Helpers for the character ports in CharRegistry1 (numpy / cv2 idioms of the Python characters, and access to
// characters that are ported in other modules).

/** Python `box.crop_frame(self.task.frame)` (numpy slicing, clipped to the frame). */
internal fun cropFrame(task: BaseCombatTask, box: Box): Mat {
    val f = task.frame ?: return Mat()
    return ImageUtil.crop(f, box)
}

/** Python `cv2.inRange(box.crop_frame(frame), *color_range_to_bound(color))` (BGR frame). */
internal fun colorMaskOfBox(task: BaseCombatTask, box: Box, color: ColorRange): Mat {
    val cropped = cropFrame(task, box)
    if (cropped.empty()) return Mat()
    return ColorUtil.maskInRange(cropped, color)
}

/** Bytes of a CV_8U Mat in row-major order (handles non-continuous sub-matrices). */
internal fun matBytes(m: Mat): ByteArray {
    if (m.empty()) return ByteArray(0)
    val c = if (m.isContinuous) m else m.clone()
    val b = ByteArray((c.total() * c.channels()).toInt())
    c.get(0, 0, b)
    return b
}

/** numpy `m[:, a:b]` for a >= 0 (empty Mat when the slice is empty). */
internal fun sliceCols(m: Mat, a: Int, b: Int): Mat {
    val w = m.cols()
    val from = min(a, w)
    val to = min(b, w)
    if (m.empty() || to <= from) return Mat()
    return m.colRange(from, to)
}

/** `np.abs(np.fft.fft(x))` (plain DFT, the inputs are a few hundred samples at most). */
internal fun fftAbs(x: DoubleArray): DoubleArray {
    val n = x.size
    val out = DoubleArray(n)
    for (k in 0 until n) {
        var re = 0.0
        var im = 0.0
        for (t in 0 until n) {
            val a = -2.0 * PI * k.toDouble() * t.toDouble() / n
            re += x[t] * cos(a)
            im += x[t] * sin(a)
        }
        out[k] = hypot(re, im)
    }
    return out
}

/** `np.sum(gray == 255, axis=0).astype(np.float32)` minus its mean. */
internal fun whiteColumnProfile(gray: Mat): DoubleArray {
    val h = gray.rows()
    val w = gray.cols()
    val bytes = matBytes(gray)
    val profile = DoubleArray(w)
    for (y in 0 until h) for (x in 0 until w) if ((bytes[y * w + x].toInt() and 0xff) == 255) profile[x] += 1.0
    val mean = if (w > 0) profile.sum() / w else 0.0
    for (i in 0 until w) profile[i] -= mean
    return profile
}

/**
 * Core of the characters' `judge_frequncy_and_amplitude`: null where Python returns 0 early (empty, narrower than
 * 64 px or not both 0 and 255 present), else (frequency, amplitude) of the strongest non-DC FFT bin.
 */
internal fun forteFrequencyAmplitude(gray: Mat): Pair<Int, Double>? {
    val height = gray.rows()
    val width = gray.cols()
    if (height == 0 || width < 64) return null
    val nonZero = Core.countNonZero(gray)
    if (nonZero == 0 || nonZero == height * width) return null // np.array_equal(np.unique(gray), [0, 255])
    val n = fftAbs(whiteColumnProfile(gray))
    var amplitude = 0.0
    var frequncy = 0
    var i = 1
    while (i < width) {
        if (n[i] > amplitude) {
            amplitude = n[i]
            frequncy = i
        }
        i += 1
    }
    return frequncy to amplitude
}

/** Loop of the characters' `calculate_forte_num`: highest segment (of [num]) whose stripe pattern matches. */
internal fun forteNumByColumns(image: Mat, num: Int, judge: (Mat) -> Boolean): Int {
    val width = image.cols()
    val step = (width.toDouble() / num).toInt()
    var forte = num
    var left = step * (forte - 1)
    while (forte > 0) {
        val gray = sliceCols(image, left, left + step)
        val score = judge(gray)
        if (score) break
        left -= step
        forte -= 1
    }
    return forte
}

// ---------------------------------------------------------------------------------------------------------------
// Characters ported in other modules (ShoreKeeper, Zhezhi, ...): accessed by name so this file compiles on its own.

private val interopLogger = Logger("CharInterop1")

/** Calls `obj.<name>(args)` by reflection; rethrows the callee's exceptions; null when no such method exists. */
internal fun callCharMethod(obj: Any, name: String, vararg args: Any?): Any? {
    val m = obj.javaClass.methods.firstOrNull { it.name == name && it.parameterCount == args.size }
    if (m == null) {
        interopLogger.warning("${obj.javaClass.simpleName} has no method $name/${args.size}")
        return null
    }
    try {
        return m.invoke(obj, *args)
    } catch (e: InvocationTargetException) {
        throw e.targetException
    }
}

/** Sets `obj.<field> = value` through its Kotlin setter (numbers converted to the setter's type). */
internal fun setCharField(obj: Any, field: String, value: Any?) {
    val setter = "set" + field.replaceFirstChar { it.uppercaseChar() }
    val m = obj.javaClass.methods.firstOrNull { it.name == setter && it.parameterCount == 1 }
    if (m == null) {
        // e.g. a setter renamed with @set:JvmName: write the Kotlin backing field
        var c: Class<*>? = obj.javaClass
        while (c != null) {
            val f = c.declaredFields.firstOrNull { it.name == field }
            if (f != null) {
                f.isAccessible = true
                f.set(obj, convertNumber(value, f.type))
                return
            }
            c = c.superclass
        }
        interopLogger.warning("${obj.javaClass.simpleName} has no field $field")
        return
    }
    try {
        m.invoke(obj, convertNumber(value, m.parameterTypes[0]))
    } catch (e: InvocationTargetException) {
        throw e.targetException
    }
}

private fun convertNumber(value: Any?, type: Class<*>): Any? =
    if (value is Number) when (type) {
        Int::class.javaPrimitiveType, Int::class.javaObjectType -> value.toInt()
        Double::class.javaPrimitiveType, Double::class.javaObjectType -> value.toDouble()
        Float::class.javaPrimitiveType, Float::class.javaObjectType -> value.toFloat()
        Long::class.javaPrimitiveType, Long::class.javaObjectType -> value.toLong()
        else -> value
    } else value

/**
 * Python (Augusta / Carlotta):
 * `for char in self.task.chars: if isinstance(char, ShoreKeeper): return char.auto_dodge(condition=self.flying)`.
 */
internal fun BaseChar.shorekeeperAutoDodge(condition: () -> Boolean): Any? {
    for (char in task.chars) {
        if (char != null && char.isInstanceOfName("ShoreKeeper")) return callCharMethod(char, "autoDodge", condition)
    }
    return null
}
