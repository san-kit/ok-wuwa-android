package com.okww.engine.core

import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Python's round(): round-half-to-even. */
fun pyRound(v: Double): Int = Math.rint(v).toInt()
fun pyRound(v: Float): Int = Math.rint(v.toDouble()).toInt()

/**
 * Rectangle on the frame, with a confidence and a name (feature name or OCR text).
 * Port of ok-script `ok.feature.Box`.
 */
class Box(
    x: Number,
    y: Number,
    width: Number = 0,
    height: Number = 0,
    var confidence: Double = 1.0,
    var name: String? = null,
) {
    var x: Int = pyRound(x.toDouble())
    var y: Int = pyRound(y.toDouble())
    var width: Int = pyRound(width.toDouble()).let { if (it <= 0) 1 else it }
    var height: Int = pyRound(height.toDouble()).let { if (it <= 0) 1 else it }

    val right get() = x + width
    val bottom get() = y + height

    fun area() = width * height

    fun center(): Pair<Int, Int> = pyRound(x + width / 2.0) to pyRound(y + height / 2.0)
    val centerX get() = x + width / 2.0
    val centerY get() = y + height / 2.0

    fun copy(
        xOffset: Number = 0, yOffset: Number = 0, widthOffset: Number = 0, heightOffset: Number = 0,
        name: String? = null,
    ) = Box(
        x + xOffset.toDouble(), y + yOffset.toDouble(),
        width + widthOffset.toDouble(), height + heightOffset.toDouble(),
        confidence, name ?: this.name
    )

    /** Centre preserving scale. */
    fun scale(widthRatio: Double, heightRatio: Double = widthRatio): Box {
        val (cx, cy) = centerX to centerY
        val nw = pyRound(width * widthRatio)
        val nh = pyRound(height * heightRatio)
        val nx = max(0, pyRound(cx - nw / 2.0))
        val ny = max(0, pyRound(cy - nh / 2.0))
        return Box(nx, ny, nw, nh, confidence, name)
    }

    fun relativeWithVariance(relativeX: Double = 0.5, relativeY: Double = 0.5): Pair<Int, Int> {
        val cx = x + width * relativeX
        val cy = y + height * relativeY
        val v = Math.random() * 0.1
        return pyRound(cx + v) to pyRound(cy + v)
    }

    fun inBoundary(boxes: List<Box>): List<Box> = boxes.filter {
        it.x >= x && it.y >= y && it.x + it.width <= x + width && it.y + it.height <= y + height
    }

    fun contains(other: Box) =
        other.x >= x && other.y >= y && other.x + other.width <= x + width && other.y + other.height <= y + height

    fun closestDistance(other: Box): Double {
        val dx = max(0, max(x, other.x) - min(right, other.right))
        val dy = max(0, max(y, other.y) - min(bottom, other.bottom))
        return if (dx == 0 && dy == 0) 0.0 else sqrt((dx * dx + dy * dy).toDouble())
    }

    fun centerDistance(other: Box): Double {
        val dx = centerX - other.centerX
        val dy = centerY - other.centerY
        return sqrt(dx * dx + dy * dy)
    }

    fun findClosestBox(direction: String, boxes: List<Box>, condition: ((Box) -> Boolean)? = null): Box? {
        var best: Box? = null
        var bestD = Double.POSITIVE_INFINITY
        for (b in boxes) {
            if (b === this) continue
            val ok = when (direction) {
                "up" -> y - (b.y + b.height / 2.0) >= 0
                "down" -> b.y - (y + height / 2.0) >= 0
                "left" -> x - (b.x + b.width / 2.0) >= 0
                "right" -> b.x - (x + width / 2.0) >= 0
                else -> true
            }
            if (!ok) continue
            if (condition != null && !condition(b)) continue
            val dx = max(max(x - (b.x + b.width), b.x - (x + width)), 0)
            val dy = max(max(y - (b.y + b.height), b.y - (y + height)), 0)
            val d = sqrt((dx * dx + dy * dy).toDouble())
            if (d < bestD) {
                bestD = d; best = b
            }
        }
        return best
    }

    override fun equals(other: Any?): Boolean =
        other is Box && other.x == x && other.y == y && other.width == width && other.height == height &&
                other.confidence == confidence && other.name == name

    override fun hashCode(): Int = ((x * 31 + y) * 31 + width) * 31 + height

    override fun toString(): String = "${name}_${"%.2f".format(confidence)}(${x},${y},${width}x${height})"

    companion object {
        fun ltrb(left: Number, top: Number, right: Number, bottom: Number, confidence: Double = 1.0, name: String? = null) =
            Box(left, top, right.toDouble() - left.toDouble(), bottom.toDouble() - top.toDouble(), confidence, name)
    }
}

/** Vertical overlap test used by [sortBoxes] (same text line). */
fun boxIntersect(a: Box, b: Box): Boolean = !(a.y > b.y + b.height || a.y + a.height < b.y)

fun compareBoxes(a: Box, b: Box): Int {
    var cmp: Int
    if (boxIntersect(a, b)) {
        cmp = a.x - b.x
        if (cmp == 0) cmp = a.y - b.y
    } else {
        cmp = a.y - b.y
        if (cmp == 0) cmp = a.x - b.x
    }
    if (cmp == 0) cmp = (a.confidence * 1000 - b.confidence * 1000).toInt()
    if (cmp == 0 && a.name != null && b.name != null) cmp = a.name!!.compareTo(b.name!!)
    return cmp
}

/**
 * Stable insertion sort with ok-script's comparator (top->bottom, left->right within a line).
 * The comparator is not a strict weak ordering, so java TimSort could throw; lists are small.
 */
fun sortBoxes(boxes: MutableList<Box>): MutableList<Box> {
    for (i in 1 until boxes.size) {
        val cur = boxes[i]
        var j = i - 1
        while (j >= 0 && compareBoxes(boxes[j], cur) > 0) {
            boxes[j + 1] = boxes[j]
            j--
        }
        boxes[j + 1] = cur
    }
    return boxes
}

fun sortedBoxes(boxes: Collection<Box>): MutableList<Box> = sortBoxes(boxes.toMutableList())

fun findHighestConfidenceBox(boxes: List<Box>?): Box? {
    if (boxes.isNullOrEmpty()) return null
    var best = boxes[0]
    for (b in boxes) if (b.confidence > best.confidence) best = b
    return best
}

/**
 * A matcher for box names, mirroring Python's `str | re.Pattern | list` arguments:
 *  - [Match.Exact]: equality
 *  - [Match.Pattern]: regex search (substring)
 *  - [Match.AnyOf]: OR of the above (priority = list order)
 */
sealed class Match {
    abstract fun matches(name: String?): Boolean
    open val parts: List<Match> get() = listOf(this)

    data class Exact(val text: String) : Match() {
        override fun matches(name: String?) = name == text
        override fun toString() = text
    }

    data class Pattern(val regex: Regex) : Match() {
        override fun matches(name: String?) = name != null && regex.containsMatchIn(name)
        override fun toString() = regex.pattern
    }

    data class AnyOf(val items: List<Match>) : Match() {
        override fun matches(name: String?) = items.any { it.matches(name) }
        override val parts: List<Match> get() = items.flatMap { it.parts }
        override fun toString() = items.joinToString("|")
    }

    companion object {
        /** Builds a matcher from String / Regex / Match / Iterable of those. */
        fun of(v: Any?): Match? = when (v) {
            null -> null
            is Match -> v
            is String -> Exact(v)
            is Regex -> Pattern(v)
            is Iterable<*> -> AnyOf(v.mapNotNull { of(it) })
            is Array<*> -> AnyOf(v.mapNotNull { of(it) })
            else -> Exact(v.toString())
        }
    }
}

/** Python helper: case-insensitive regex. */
fun re(pattern: String, ignoreCase: Boolean = false): Regex =
    if (ignoreCase) Regex(pattern, RegexOption.IGNORE_CASE) else Regex(pattern)

fun findBoxesByName(boxes: List<Box>, names: Any?): List<Box> {
    val m = Match.of(names) ?: return boxes
    return boxes.filter { m.matches(it.name) }
}

fun findBoxByName(boxes: List<Box>, names: Any?): Box? {
    val m = Match.of(names) ?: return boxes.firstOrNull()
    for (part in m.parts) {
        boxes.firstOrNull { part.matches(it.name) }?.let { return it }
    }
    return null
}

fun getBoundingBox(boxes: List<Box>): Box {
    require(boxes.isNotEmpty()) { "empty boxes" }
    val l = boxes.minOf { it.x }
    val t = boxes.minOf { it.y }
    val r = boxes.maxOf { it.right }
    val b = boxes.maxOf { it.bottom }
    return Box(l, t, r - l, b - t)
}

fun findBoxesWithinBoundary(boxes: List<Box>, boundary: Box, sort: Boolean = true): List<Box> {
    val r = boxes.filter { boundary.contains(it) }.toMutableList()
    return if (sort) sortBoxes(r) else r
}

fun averageWidth(boxes: List<Box>): Int = if (boxes.isEmpty()) 0 else boxes.sumOf { it.width } / boxes.size

fun relativeBox(
    frameWidth: Int, frameHeight: Int, x: Double, y: Double, toX: Double = 1.0, toY: Double = 1.0,
    width: Double = 0.0, height: Double = 0.0, name: String? = null, confidence: Double = 1.0,
): Box {
    val w = if (width == 0.0) toX - x else width
    val h = if (height == 0.0) toY - y else height
    return Box(
        pyRound(x * frameWidth), pyRound(y * frameHeight), pyRound(w * frameWidth), pyRound(h * frameHeight),
        confidence, name
    )
}

/** Python truthiness used by wait_until and friends. */
fun truthy(v: Any?): Boolean = when (v) {
    null -> false
    is Boolean -> v
    is Collection<*> -> v.isNotEmpty()
    is Map<*, *> -> v.isNotEmpty()
    is Array<*> -> v.isNotEmpty()
    is Number -> v.toDouble() != 0.0
    is CharSequence -> v.isNotEmpty()
    is Unit -> false
    else -> true
}
