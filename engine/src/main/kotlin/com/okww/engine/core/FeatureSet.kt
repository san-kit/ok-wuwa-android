package com.okww.engine.core

import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.MatOfByte
import org.opencv.core.Rect
import org.opencv.core.Scalar
import org.opencv.core.Size
import org.opencv.imgcodecs.Imgcodecs
import org.opencv.imgproc.Imgproc
import java.io.File
import java.util.zip.ZipFile
import kotlin.math.max
import kotlin.math.min

/** Where template crop PNGs come from (a folder on disk, the APK's assets, ...). */
interface TemplateSource {
    /** File names (no directories) of all crops, e.g. "char_1_text_3168x1440_2950_300.png". */
    fun listFiles(): List<String>
    fun read(fileName: String): ByteArray
    /** Changes when the source content changes (used to hot-reload during development). */
    fun signature(): Long = 0
    /**
     * Whether a crop from this source replaces a feature of the same name from an earlier source. False for the
     * custom-script folder (`ok_tasks/assets/templates`): like ok-script's `_merge_features(overwrite=False)` the
     * app's own templates win there, so a user template can never break a built-in task.
     */
    val overrides: Boolean get() = true
}

/**
 * Crops in a folder. A missing folder is simply empty. With [lenient] (user-managed folders) files whose names
 * are not `{name}_{W}x{H}_{x}_{y}.png` are skipped instead of failing the whole template index.
 */
class DirTemplateSource(
    private val dir: File,
    private val lenient: Boolean = false,
    override val overrides: Boolean = true,
) : TemplateSource {
    override fun listFiles(): List<String> = dir.listFiles()
        ?.filter { it.isFile && it.name.endsWith(".png") && (!lenient || FeatureSet.CROP_REGEX.matches(it.name)) }
        ?.map { it.name } ?: emptyList()
    override fun read(fileName: String): ByteArray = File(dir, fileName).readBytes()
    override fun signature(): Long = dir.lastModified() + (dir.listFiles()?.size ?: 0)
    override fun toString() = "Dir(${dir.path})"
}

/** Reads crops stored under [prefix] inside a zip (e.g. the installed APK: "assets/templates/"). */
class ZipTemplateSource(private val zipPath: String, private val prefix: String = "assets/templates/") : TemplateSource {
    private val zip by lazy { ZipFile(zipPath) }
    override fun listFiles(): List<String> = zip.entries().asSequence()
        .filter { !it.isDirectory && it.name.startsWith(prefix) && it.name.endsWith(".png") }
        .map { it.name.removePrefix(prefix) }
        .filter { !it.contains('/') }
        .toList()

    override fun read(fileName: String): ByteArray = zip.getInputStream(zip.getEntry(prefix + fileName)).use { it.readBytes() }
    override fun toString() = "Zip($zipPath!$prefix)"
}

class TemplateFormatError(msg: String) : IllegalArgumentException(msg)

class Feature(var mat: Mat, val x: Int, val y: Int, val scaling: Double) {
    val width get() = mat.cols()
    val height get() = mat.rows()
    var mask: Mat? = null
    /** Cut from a 16:9 PC screenshot (mapped into the mobile UI safe area). */
    var pcOrigin = false
    /**
     * Alternative x (centre anchored) for PC templates that ok-script maps by screen half: on 16:9 both are the same,
     * on the wider phone canvas the element may be either edge or centre anchored, so the search covers both.
     */
    var altX: Int? = null
    /** Moved by a [HudRemap] rule (PC HUD element at its phone position): searched in a wider window. */
    var remapped = false
    internal val templateCache = HashMap<Any, Any>()
    override fun toString() = "Feature($x,$y,${width}x$height,s=$scaling)"
}

private data class CropInfo(val name: String, val file: String, val source: TemplateSource, val refW: Int, val refH: Int, val x: Int, val y: Int)

/**
 * Python's adjust_coordinates / scale_by_anchor, extended with an optional horizontal "UI canvas" inset:
 * the WW mobile client lays out its 16:9 PC UI inside a safe area that is inset from the screen edges
 * (left [insetLo] / right [insetHi] pixels). With zero insets this is exactly ok-script's behaviour.
 */
object Anchor {
    fun scaleByAnchor(
        v: Double, imageDim: Double, screenDim: Double, scale: Double, center: Boolean,
        insetLo: Double = 0.0, insetHi: Double = 0.0,
    ): Int = when {
        center -> pyRound((insetLo + screenDim - insetHi) * 0.5 + (v - imageDim * 0.5) * scale)
        v > imageDim / 2 -> pyRound(screenDim - insetHi - pyRound((imageDim - v) * scale))
        else -> pyRound(insetLo + v * scale)
    }

    data class Adjusted(val x: Int, val y: Int, val w: Int, val h: Int, val scale: Double)

    fun scaleFor(screenW: Int, screenH: Int, imageW: Int, imageH: Int, insetL: Double = 0.0, insetR: Double = 0.0): Double =
        if (screenW != -1 && screenH != -1 && (screenW != imageW || screenH != imageH || insetL != 0.0 || insetR != 0.0))
            min((screenW - insetL - insetR) / imageW, screenH.toDouble() / imageH) else 1.0

    fun adjust(
        x: Double, y: Double, w: Double, h: Double, screenW: Int, screenH: Int, imageW: Int, imageH: Int,
        hcenter: Boolean = false, vcenter: Boolean = false, insetL: Double = 0.0, insetR: Double = 0.0,
    ): Adjusted {
        val scale = scaleFor(screenW, screenH, imageW, imageH, insetL, insetR)
        val nw = pyRound(w * scale)
        val nh = pyRound(h * scale)
        val nx = scaleByAnchor(x, imageW.toDouble(), screenW.toDouble(), scale, hcenter, insetL, insetR)
        val ny = scaleByAnchor(y, imageH.toDouble(), screenH.toDouble(), scale, vcenter)
        return Adjusted(nx, ny, nw, nh, scale)
    }
}

/**
 * Template store + matcher. Port of ok-script FeatureSet (crop-folder flavour).
 * Sources later in the list override earlier ones with the same feature name (user overrides).
 */
class FeatureSet(
    private val sources: List<TemplateSource>,
    val defaultHorizontalVariance: Double = 0.002,
    val defaultVerticalVariance: Double = 0.002,
    defaultThreshold: Double = 0.8,
    private val featureProcessor: ((String, Feature) -> Unit)? = null,
    private val hcenterFeatures: Set<String> = emptySet(),
    private val vcenterFeatures: Set<String> = emptySet(),
) {
    val defaultThreshold = if (defaultThreshold == 0.0) 0.95 else defaultThreshold

    /**
     * Horizontal UI safe-area insets as fractions of the frame width. Applied to templates cut from 16:9 (PC)
     * reference screenshots; templates cut from other aspect ratios (the phone itself) are mapped without insets.
     */
    @Volatile
    var uiInsetLeft = 0.0
    @Volatile
    var uiInsetRight = 0.0

    /** Optional extra size factor per feature (e.g. PC portraits are drawn 1.25x larger on the mobile HUD). */
    @Volatile
    var extraScale: ((String) -> Double)? = null

    /** Moves PC in-world HUD templates to their phone positions (see [HudRemap]). */
    @Volatile
    var hudRemap: HudRemap? = null

    fun insetsFor(refW: Int, refH: Int, frameW: Int): Pair<Double, Double> =
        if (isPcRatio(refW, refH)) uiInsetLeft * frameW to uiInsetRight * frameW else 0.0 to 0.0

    var width = 0; private set
    var height = 0; private set
    private val lock = Any()
    private val featureDict = HashMap<String, Feature>()
    private val boxDict = HashMap<String, Box>()
    private var index: Map<String, CropInfo>? = null
    private var indexSignature = Long.MIN_VALUE
    private val rawCache = HashMap<String, Mat>()

    private val cropRegex = CROP_REGEX

    private fun currentSignature() = sources.sumOf { it.signature() }

    private fun index(): Map<String, CropInfo> {
        val sig = currentSignature()
        index?.let { if (sig == indexSignature) return it }
        val map = LinkedHashMap<String, CropInfo>()
        for (src in sources) {
            for (file in src.listFiles()) {
                val m = cropRegex.matchEntire(file) ?: throw TemplateFormatError("Bad template file name: $file in $src")
                val (name, w, h, x, y) = m.destructured
                val info = CropInfo(name, file, src, w.toInt(), h.toInt(), x.toInt(), y.toInt())
                if (info.refW <= 0 || info.refH <= 0 || info.x >= info.refW || info.y >= info.refH)
                    throw TemplateFormatError("Invalid template geometry: $file")
                if (src.overrides || name !in map) map[name] = info // later sources override (unless marked otherwise)
            }
        }
        if (index != null && sig != indexSignature) {
            // content changed: drop everything so that edits are picked up
            featureDict.clear(); boxDict.clear(); rawCache.clear()
        }
        index = map
        indexSignature = sig
        return map
    }

    fun allNames(): Set<String> = synchronized(lock) { index().keys }

    /** Drops every cached template so that changed files are re-read. */
    fun reload() = synchronized(lock) {
        featureDict.clear(); boxDict.clear(); rawCache.clear()
        index = null
        indexSignature = Long.MIN_VALUE
    }

    fun featureExists(name: String): Boolean = synchronized(lock) { index().containsKey(name) }

    /** Call with each new frame size. Clears scaled features when the size changes. */
    fun checkSize(frameWidth: Int, frameHeight: Int) {
        if (frameWidth == width && frameHeight == height) return
        synchronized(lock) {
            if (frameWidth != width || frameHeight != height) {
                width = frameWidth; height = frameHeight
                featureDict.clear(); boxDict.clear()
            }
        }
    }

    fun checkSize(frame: Mat) = checkSize(frame.cols(), frame.rows())

    private fun isHCenter(name: String) = name.contains("hcenter") || name in hcenterFeatures
    private fun isVCenter(name: String) = name.contains("vcenter") || name in vcenterFeatures

    private fun ensureFeature(name: String): Feature? {
        featureDict[name]?.let { return it }
        synchronized(lock) {
            featureDict[name]?.let { return it }
            val info = index()[name] ?: return null
            val raw = rawCache.getOrPut(info.file + "@" + info.source.toString()) {
                val bytes = info.source.read(info.file)
                val m = Imgcodecs.imdecode(MatOfByte(*bytes), Imgcodecs.IMREAD_COLOR)
                if (m.empty()) throw TemplateFormatError("Could not decode ${info.file}")
                if (info.x + m.cols() > info.refW || info.y + m.rows() > info.refH)
                    throw TemplateFormatError("Template exceeds reference frame: ${info.file}")
                m
            }
            var x = info.x
            var y = info.y
            var mat = raw
            var scale = 1.0
            val remapBox = if (width > 0 && height > 0 && isPcRatio(info.refW, info.refH)) {
                val f = 3840.0 / info.refW
                hudRemap?.mapBox(name, info.x * f, info.y * f, raw.cols() * f, raw.rows() * f, width, height)
            } else null
            if (remapBox != null) {
                x = remapBox.x; y = remapBox.y
                scale = remapBox.width.toDouble() / raw.cols()
                if (remapBox.width != raw.cols() || remapBox.height != raw.rows()) {
                    mat = Mat()
                    Imgproc.resize(raw, mat, Size(remapBox.width.toDouble(), remapBox.height.toDouble()), 0.0, 0.0, Imgproc.INTER_AREA)
                } else mat = raw.clone()
            } else if (width > 0 && height > 0) {
                val (il, ir) = insetsFor(info.refW, info.refH, width)
                val a = Anchor.adjust(
                    info.x.toDouble(), info.y.toDouble(), raw.cols().toDouble(), raw.rows().toDouble(),
                    width, height, info.refW, info.refH, isHCenter(name), isVCenter(name), il, ir
                )
                x = a.x; y = a.y; scale = a.scale
                val extra = extraScale?.invoke(name) ?: 1.0
                val w = max(1, if (extra == 1.0) a.w else pyRound(a.w * extra))
                val h = max(1, if (extra == 1.0) a.h else pyRound(a.h * extra))
                if (w != raw.cols() || h != raw.rows()) {
                    mat = Mat()
                    Imgproc.resize(raw, mat, Size(w.toDouble(), h.toDouble()), 0.0, 0.0, Imgproc.INTER_LINEAR)
                } else mat = raw.clone()
            }
            val feature = Feature(mat, x, y, scale)
            if (remapBox != null) {
                feature.pcOrigin = true
                feature.remapped = true
            } else if (width > 0 && height > 0 && isPcRatio(info.refW, info.refH)) {
                feature.pcOrigin = true
                val (il, ir) = insetsFor(info.refW, info.refH, width)
                if (!isHCenter(name) && (il > 0 || ir > 0 || width.toDouble() / height > 16.0 / 9 + 0.02)) {
                    val sc = Anchor.scaleFor(width, height, info.refW, info.refH, il, ir)
                    val cx = Anchor.scaleByAnchor(info.x.toDouble(), info.refW.toDouble(), width.toDouble(), sc, true, il, ir)
                    if (kotlin.math.abs(cx - x) > 2) feature.altX = cx
                }
            }
            featureDict[name] = feature
            boxDict[name] = Box(x, y, mat.cols(), mat.rows(), name = name)
            featureProcessor?.invoke(name, feature)
            return feature
        }
    }

    fun getFeature(name: String): Feature? = ensureFeature(name)

    /** Scaled box of a template (incl. `box_*` region crops) for the current frame size. */
    fun getBox(name: String): Box? {
        ensureFeature(name) ?: return null
        return boxDict[name]?.copy()
    }

    /**
     * Template matching. Returns boxes in frame coordinates; for a list of names results are merged and sorted.
     * Mirrors FeatureSet.find_feature semantics (variance windows, thresholds, gray/canny, masks, target_height, NMS).
     */
    fun findFeature(
        mat: Mat?, names: List<String>?, horizontalVariance: Double = 0.0, verticalVariance: Double = 0.0,
        threshold: Double = 0.0, useGrayScale: Boolean = false,
        x: Double = -1.0, y: Double = -1.0, toX: Double = -1.0, toY: Double = -1.0, width: Double = -1.0, height: Double = -1.0,
        box: Box? = null, cannyLower: Int = 0, cannyHigher: Int = 0,
        frameProcessor: ((Mat) -> Mat)? = null, template: Mat? = null, maskFunction: ((Mat) -> Mat)? = null,
        matchMethod: Int = Imgproc.TM_CCOEFF_NORMED, limit: Int = 0, targetHeight: Int = 0,
        nameForTemplate: String? = null,
    ): MutableList<Box> {
        if (mat == null || mat.empty()) return mutableListOf()
        checkSize(mat)
        val list = names ?: listOf(nameForTemplate ?: "template")
        val results = ArrayList<Box>()
        for (n in list) {
            results += matchOne(
                mat, n, horizontalVariance, verticalVariance, threshold, useGrayScale, x, y, toX, toY, width, height,
                box, cannyLower, cannyHigher, frameProcessor, if (names == null) template else template, maskFunction,
                matchMethod, limit, targetHeight
            )
        }
        return if (list.size > 1) sortBoxes(results) else results
    }

    private fun matchOne(
        mat: Mat, name: String, hVar0: Double, vVar0: Double, threshold0: Double, useGray: Boolean,
        x: Double, y: Double, toX: Double, toY: Double, width0: Double, height0: Double, box: Box?,
        cannyLower: Int, cannyHigher: Int, frameProcessor: ((Mat) -> Mat)?, template0: Mat?, maskFunction: ((Mat) -> Mat)?,
        method: Int, limit: Int, targetHeight: Int,
    ): List<Box> {
        val threshold = if (threshold0 == 0.0) defaultThreshold else threshold0
        val hVar = if (hVar0 == 0.0) defaultHorizontalVariance else hVar0
        val vVar = if (vVar0 == 0.0) defaultVerticalVariance else vVar0
        val feature: Feature? = if (template0 == null) (ensureFeature(name)
            ?: throw IllegalArgumentException("FeatureSet: $name not found in featureDict")) else null
        var template: Mat = template0 ?: feature!!.mat
        val frameW = mat.cols()
        val frameH = mat.rows()
        val x1: Int
        val y1: Int
        val x2: Int
        val y2: Int
        if (box != null) {
            x1 = max(box.x, 0); y1 = max(box.y, 0)
            x2 = min(box.x + box.width, frameW); y2 = min(box.y + box.height, frameH)
        } else if (x != -1.0 && y != -1.0) {
            val w = if (width0 == -1.0) toX - x else width0
            val h = if (height0 == -1.0) toY - y else height0
            x1 = pyRound(x * frameW); y1 = pyRound(y * frameH)
            x2 = pyRound((x + w) * frameW); y2 = pyRound((y + h) * frameH)
        } else if (feature == null) {
            x1 = 0; y1 = 0; x2 = frameW; y2 = frameH
        } else {
            var xo = this.width * hVar
            var yo = this.height * vVar
            if (feature.scaling != 1.0) {
                if (hVar == 0.0) xo = 1.0
                if (vVar == 0.0) yo = 1.0
            }
            if (feature.pcOrigin) yo = max(yo, this.height * PC_MIN_VERTICAL_VARIANCE)
            if (feature.remapped) {
                xo = max(xo, this.width * REMAP_MIN_VARIANCE_X)
                yo = max(yo, this.height * REMAP_MIN_VARIANCE_Y)
            }
            var fx1 = feature.x
            var fx2 = feature.x + feature.width
            feature.altX?.let { ax ->
                fx1 = min(fx1, ax); fx2 = max(fx2, ax + feature.width)
            }
            x1 = max(0, pyRound(fx1 - xo)); y1 = max(0, pyRound(feature.y - yo))
            x2 = min(this.width, pyRound(fx2 + xo))
            y2 = min(this.height, pyRound(feature.y + feature.height + yo))
        }
        if (x2 <= x1 || y2 <= y1) return emptyList()
        // Every Mat made here is released at the end: the search view keeps the whole frame alive otherwise.
        val temps = ArrayList<Mat>(4)
        fun <M : Mat> tmp(m: M): M = m.also { temps += it }
        try {
        var search: Mat = tmp(mat.submat(Rect(x1, y1, x2 - x1, y2 - y1)))
        if (search.channels() == 4) search = tmp(ColorUtil.bgr(search))
        val featureW = template.cols()
        val featureH = template.rows()
        val gray = useGray || (cannyLower != 0 && cannyHigher != 0)
        if (gray) {
            val key = Triple(useGray, cannyLower, cannyHigher)
            val g = tmp(Mat())
            if (search.channels() != 1) Imgproc.cvtColor(search, g, Imgproc.COLOR_BGR2GRAY) else search.copyTo(g)
            if (cannyLower != 0 && cannyHigher != 0) Imgproc.Canny(g, g, cannyLower.toDouble(), cannyHigher.toDouble())
            search = g
            val cached = feature?.templateCache?.get(key) as Mat?
            if (cached != null) template = cached else {
                val t = Mat()
                if (template.channels() != 1) Imgproc.cvtColor(template, t, Imgproc.COLOR_BGR2GRAY) else template.copyTo(t)
                if (cannyLower != 0 && cannyHigher != 0) Imgproc.Canny(t, t, cannyLower.toDouble(), cannyHigher.toDouble())
                template = t
                feature?.templateCache?.put(key, t)
            }
        }
        var mask: Mat? = null
        if (feature != null) {
            if (feature.mask == null && maskFunction != null) feature.mask = maskFunction(feature.mat)
            mask = feature.mask
        } else if (maskFunction != null) mask = maskFunction(template)

        if (frameProcessor != null) {
            val processed = frameProcessor(search)
            if (processed !== search && processed !== mat) tmp(processed)
            search = processed
        }

        if (template.cols() > search.cols() || template.rows() > search.rows()) {
            Log.e("FeatureSet", "feature template $name ${box?.name ?: ""} size greater than search area ${template.cols()}x${template.rows()} > ${search.cols()}x${search.rows()}")
            return emptyList()
        }
        var scale = 1.0
        if (targetHeight > 0 && frameH >= 1.5 * targetHeight) {
            scale = targetHeight.toDouble() / frameH
            val s = tmp(Mat())
            Imgproc.resize(search, s, Size(pyRound(search.cols() * scale).toDouble().coerceAtLeast(1.0), pyRound(search.rows() * scale).toDouble().coerceAtLeast(1.0)), 0.0, 0.0, Imgproc.INTER_AREA)
            search = s
            val key = listOf("resize", gray, cannyLower, cannyHigher, scale, mask != null)
            @Suppress("UNCHECKED_CAST")
            val cached = feature?.templateCache?.get(key) as Pair<Mat, Mat?>?
            if (cached != null) {
                template = cached.first; mask = cached.second
            } else {
                val t = Mat()
                Imgproc.resize(template, t, Size(0.0, 0.0), scale, scale, Imgproc.INTER_AREA)
                var m2: Mat? = null
                if (mask != null) {
                    m2 = Mat(); Imgproc.resize(mask, m2, Size(t.cols().toDouble(), t.rows().toDouble()), 0.0, 0.0, Imgproc.INTER_NEAREST)
                }
                template = t; mask = m2
                feature?.templateCache?.put(key, t to m2)
            }
            if (template.cols() > search.cols() || template.rows() > search.rows()) return emptyList()
        }
        // type compatibility
        if (search.channels() != template.channels()) {
            if (search.channels() == 3 && template.channels() == 1) {
                val t = tmp(Mat()); Imgproc.cvtColor(template, t, Imgproc.COLOR_GRAY2BGR); template = t
            } else if (search.channels() == 1 && template.channels() == 3) {
                val s = tmp(Mat()); Imgproc.cvtColor(search, s, Imgproc.COLOR_GRAY2BGR); search = s
            }
        }
        if (search.depth() != template.depth()) {
            val t = tmp(Mat()); template.convertTo(t, search.depth()); template = t
        }
        val result = tmp(Mat())
        if (mask != null) Imgproc.matchTemplate(search, template, result, method, mask)
        else Imgproc.matchTemplate(search, template, result, method)
        sanitize(result)
        val boxes = ArrayList<Box>()
        val single = limit == 1 && method == Imgproc.TM_CCOEFF_NORMED
        if (single) {
            val mm = Core.minMaxLoc(result)
            if (mm.maxVal >= threshold) {
                boxes += Box(
                    pyRound(mm.maxLoc.x / scale) + x1, pyRound(mm.maxLoc.y / scale) + y1, featureW, featureH,
                    mm.maxVal, name
                )
            }
        } else {
            for ((px, py, score) in filterAndSortMatches(result, threshold, template.cols(), template.rows())) {
                boxes += Box(pyRound(px / scale) + x1, pyRound(py / scale) + y1, featureW, featureH, score.toDouble(), name)
            }
            sortBoxes(boxes)
        }
        return if (limit > 0 && boxes.size > limit) boxes.subList(0, limit).toList() else boxes
        } finally {
            for (m in temps) m.release()
        }
    }

    private fun sanitize(result: Mat) {
        Core.patchNaNs(result, 0.0)
        val ok = Mat()
        Core.inRange(result, Scalar(-1.5), Scalar(1.5), ok)
        val bad = Mat()
        Core.bitwise_not(ok, bad)
        if (Core.countNonZero(bad) > 0) result.setTo(Scalar(0.0), bad)
        ok.release(); bad.release()
    }

    companion object {
        /** Split-template file name `{name}_{W}x{H}_{x}_{y}.png` (geometry parsed from the right, like ok-script). */
        val CROP_REGEX = Regex("^(.+)_([0-9]+)x([0-9]+)_([0-9]+)_([0-9]+)\\.png$")

        /** PC layouts are reproduced on mobile to within a few pixels vertically. */
        const val PC_MIN_VERTICAL_VARIANCE = 0.0045
        /** Search window of remapped HUD templates (the phone layout is measured to a few px). */
        const val REMAP_MIN_VARIANCE_X = 0.006
        const val REMAP_MIN_VARIANCE_Y = 0.012

        fun isPcRatio(w: Int, h: Int) = kotlin.math.abs(w.toDouble() / h - 16.0 / 9.0) < 0.02

        /** Greedy non-overlapping NMS like ok-script filter_and_sort_matches. Returns (x, y, score). */
        fun filterAndSortMatches(result: Mat, threshold: Double, w: Int, h: Int): List<Triple<Int, Int, Float>> {
            val rows = result.rows()
            val cols = result.cols()
            if (rows == 0 || cols == 0) return emptyList()
            val data = FloatArray(rows * cols)
            val r32 = if (result.type() == CvType.CV_32F) result else Mat().also { result.convertTo(it, CvType.CV_32F) }
            r32.get(0, 0, data)
            val idx = ArrayList<Int>()
            val th = threshold.toFloat()
            for (i in data.indices) if (data[i] >= th) idx += i
            if (idx.isEmpty()) return emptyList()
            // stable descending by score
            val sorted = idx.sortedWith(Comparator { a, b -> data[b].compareTo(data[a]) })
            val covered = BooleanArray(rows * cols)
            val out = ArrayList<Triple<Int, Int, Float>>()
            for (i in sorted) {
                if (covered[i]) continue
                val py = i / cols
                val px = i % cols
                out += Triple(px, py, data[i])
                val yFrom = max(0, py - h + 1)
                val yTo = min(rows, py + h)
                val xFrom = max(0, px - w + 1)
                val xTo = min(cols, px + w)
                for (yy in yFrom until yTo) {
                    val base = yy * cols
                    for (xx in xFrom until xTo) covered[base + xx] = true
                }
            }
            return out
        }
    }
}
