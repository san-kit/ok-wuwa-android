package com.okww.android.ui

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** A feature box of the markup editor, in IMAGE pixel coordinates. [id] is local (colour + selection). */
data class EditBox(val id: Int, val name: String, val x: Double, val y: Double, val w: Double, val h: Double) {
    fun contains(px: Double, py: Double) = px >= x && px <= x + w && py >= y && py <= y + h
}

/** Pure helpers of the Templates page / markup editor (kept free of Android types so they are unit tested). */
object MarkupLogic {
    /** Smallest box a drag creates (MarkUpWindow ignores drags below 3 px). */
    const val MIN_DRAW = 3
    const val MAX_SCALE = 50f
    private val INVALID_CHARS = Regex("[<>:\"/\\\\|?*\\x00-\\x1f]")

    /**
     * MarkUpWindow's high-contrast colour per box id (golden-ratio hue, avoiding red/blue which are used for
     * selection and the image itself), as ARGB.
     */
    fun boxColorArgb(id: Int): Int {
        var hue = (id * 0.618033988749895) % 1.0
        if (hue in 0.0..0.15 || hue in 0.55..0.65) hue = (hue + 0.25) % 1.0
        val s = 0.7 + (id % 3) * 0.1
        val v = 0.6 + (id % 2) * 0.3
        return hsvToArgb(hue, s, v)
    }

    fun hsvToArgb(h: Double, s: Double, v: Double): Int {
        val hh = (h % 1.0) * 6.0
        val i = floor(hh).toInt() % 6
        val f = hh - floor(hh)
        val p = v * (1 - s)
        val q = v * (1 - s * f)
        val t = v * (1 - s * (1 - f))
        val (r, g, b) = when (i) {
            0 -> Triple(v, t, p)
            1 -> Triple(q, v, p)
            2 -> Triple(p, v, t)
            3 -> Triple(p, q, v)
            4 -> Triple(t, p, v)
            else -> Triple(v, p, q)
        }
        fun c(x: Double) = (x * 255).roundToInt().coerceIn(0, 255)
        return (0xFF shl 24) or (c(r) shl 16) or (c(g) shl 8) or c(b)
    }

    /**
     * BBoxDialog validation: a name is required, filename-safe (it becomes a crop file name) and may only be used by
     * one image. [owners] maps every name in use to its image (incl. the other boxes of the current image).
     */
    fun validateName(name: String, originalName: String, owners: Map<String, String>): String? {
        val n = name.trim()
        if (n.isEmpty()) return "Name required"
        if (INVALID_CHARS.containsMatchIn(n)) return "Not allowed: < > : \" / \\ | ? *"
        if (n != originalName) owners[n]?.let { return "Already exists in '$it'" }
        return null
    }

    /** Names in use → image, for validating a box of [currentFile] (its saved names come from [boxes] instead). */
    fun ownersFor(allOwners: Map<String, String>, currentFile: String, boxes: List<EditBox>, editingId: Int?): Map<String, String> {
        val out = allOwners.filterValues { it != currentFile }.toMutableMap()
        for (b in boxes) if (b.id != editingId && b.name.isNotBlank()) out[b.name] = currentFile
        return out
    }

    /** Rect spanned by two image points, clamped to the image and rounded to whole pixels; null if too small. */
    fun rectFrom(ax: Double, ay: Double, bx: Double, by: Double, imgW: Int, imgH: Int): IntArray? {
        val x1 = min(ax, bx).coerceIn(0.0, imgW.toDouble()).roundToInt()
        val y1 = min(ay, by).coerceIn(0.0, imgH.toDouble()).roundToInt()
        val x2 = max(ax, bx).coerceIn(0.0, imgW.toDouble()).roundToInt()
        val y2 = max(ay, by).coerceIn(0.0, imgH.toDouble()).roundToInt()
        if (x2 - x1 < MIN_DRAW || y2 - y1 < MIN_DRAW) return null
        return intArrayOf(x1, y1, x2 - x1, y2 - y1)
    }

    /** The smallest box under an image point (so a small box inside a big one stays selectable). */
    fun hitTest(boxes: List<EditBox>, x: Double, y: Double, slop: Double = 0.0): EditBox? =
        boxes.filter { it.x - slop <= x && x <= it.x + it.w + slop && it.y - slop <= y && y <= it.y + it.h + slop }
            .minByOrNull { it.w * it.h }

    fun matchesSearch(file: String, categories: List<String>, query: String): Boolean {
        val q = query.trim()
        if (q.isEmpty()) return true
        return file.contains(q, ignoreCase = true) || categories.any { it.contains(q, ignoreCase = true) }
    }

    fun sameBoxes(a: List<EditBox>, b: List<EditBox>): Boolean =
        a.size == b.size && a.zip(b).all { (p, q) ->
            p.name == q.name && abs(p.x - q.x) < 1e-6 && abs(p.y - q.y) < 1e-6 && abs(p.w - q.w) < 1e-6 && abs(p.h - q.h) < 1e-6
        }
}

/**
 * Image → canvas mapping of the markup editor: canvas = image * [scale] + offset. The scale never goes below
 * fit-to-view (like MarkUpWindow) and the image is kept centred / inside the canvas.
 */
data class Viewport(val scale: Float, val ox: Float, val oy: Float) {
    fun toImageX(cx: Float) = (cx - ox) / scale
    fun toImageY(cy: Float) = (cy - oy) / scale

    companion object {
        fun fitScale(cw: Float, ch: Float, iw: Int, ih: Int): Float =
            if (iw <= 0 || ih <= 0 || cw <= 0 || ch <= 0) 1f else min(cw / iw, ch / ih)

        fun fit(cw: Float, ch: Float, iw: Int, ih: Int): Viewport {
            val s = fitScale(cw, ch, iw, ih)
            return Viewport(s, (cw - iw * s) / 2, (ch - ih * s) / 2)
        }

        fun clamp(v: Viewport, cw: Float, ch: Float, iw: Int, ih: Int): Viewport {
            val s = v.scale.coerceIn(fitScale(cw, ch, iw, ih), max(MarkupLogic.MAX_SCALE, fitScale(cw, ch, iw, ih)))
            fun axis(o: Float, c: Float, size: Float) = if (size <= c) (c - size) / 2 else o.coerceIn(c - size, 0f)
            return Viewport(s, axis(v.ox, cw, iw * s), axis(v.oy, ch, ih * s))
        }

        /** Pinch: zoom by [zoom] around the canvas point ([cx], [cy]) and pan by ([px], [py]). */
        fun transform(v: Viewport, cx: Float, cy: Float, zoom: Float, px: Float, py: Float, cw: Float, ch: Float, iw: Int, ih: Int): Viewport {
            val s = (v.scale * zoom).coerceIn(fitScale(cw, ch, iw, ih), max(MarkupLogic.MAX_SCALE, fitScale(cw, ch, iw, ih)))
            val ix = v.toImageX(cx)
            val iy = v.toImageY(cy)
            return clamp(Viewport(s, cx - ix * s + px, cy - iy * s + py), cw, ch, iw, ih)
        }
    }
}
