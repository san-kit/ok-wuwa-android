package com.okww.engine.core

import org.opencv.core.Mat
import org.opencv.core.Point
import org.opencv.core.Scalar
import org.opencv.imgproc.Imgproc
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Screenshot files (port of ok-script `core/screenshot.py` naming + the Diagnosis page's `list_shots`).
 *
 * A screenshot named `log/log_error` is saved as `<folder>/log/<yyyy-MM-dd_HH-mm-ss-SSS>_log_error_original.png`;
 * when boxes are drawn, `..._boxed.png` with the same stem is written next to it.
 */
object Screenshots {
    const val ORIGINAL = "original"
    const val BOXED = "boxed"
    private val SUFFIXES = listOf(ORIGINAL, BOXED)
    const val MAX_SHOTS = 200

    /** `2024-05-01_12-30-45-123_` (ok-script TIME_PREFIX also accepts a missing millisecond part). */
    private val TIME_PREFIX = Regex("^(\\d{4}-\\d{2}-\\d{2})_(\\d{2})-(\\d{2})-(\\d{2})(?:-\\d+)?_?")
    private val UNSAFE = Regex("[\\\\/:*?\"<>|\\x00-\\x1f]")

    private val tsFmt = ThreadLocal.withInitial { SimpleDateFormat("yyyy-MM-dd_HH-mm-ss-SSS", Locale.US) }

    fun timestamp(now: Date = Date()): String = tsFmt.get().format(now)

    /** Whitespace → `_`, characters that are invalid in file names removed (ok-script `sanitize_filename`). */
    fun sanitize(name: String): String = name.trim().replace(Regex("\\s+"), "_").replace(UNSAFE, "").trim('.')

    /** `<yyyy-MM-dd_HH-mm-ss-SSS>_<name>` (ok-script `screenshot_file_stem`). */
    fun fileStem(name: String?, now: Date = Date()): String {
        val n = name?.let { sanitize(it) }.orEmpty().ifEmpty { "screenshot" }
        return "${timestamp(now)}_$n"
    }

    /** Splits `sub/dir/name` into a safe relative sub folder (no `..`, empty or absolute parts) and the base name. */
    fun splitName(name: String): Pair<String, String> {
        val n = name.replace('\\', '/')
        val dir = n.substringBeforeLast('/', "").split('/')
            .map { sanitize(it) }.filter { it.isNotEmpty() && it != "." && it != ".." }.joinToString("/")
        return dir to n.substringAfterLast('/')
    }

    /** Appends `_2`, `_3`… while `<stem>_original.png` exists so an original/boxed pair keeps one stem. */
    fun uniqueStem(dir: File, stem: String): String {
        var candidate = stem
        var i = 2
        while (File(dir, "${candidate}_$ORIGINAL.png").exists()) candidate = "${stem}_${i++}"
        return candidate
    }

    /**
     * Writes `<stem>_original.png` (and `<stem>_boxed.png` when [boxes] is not empty) synchronously.
     * Returns the original file.
     */
    fun save(folder: File, name: String, frame: Mat, boxes: List<Box>? = null, now: Date = Date()): File {
        val (sub, base) = splitName(name)
        val dir = if (sub.isEmpty()) folder else File(folder, sub)
        dir.mkdirs()
        val stem = synchronized(this) {
            val s = uniqueStem(dir, fileStem(base, now))
            // reserve the name before writing so concurrent saves within the same millisecond do not collide
            File(dir, "${s}_$ORIGINAL.png").createNewFile()
            s
        }
        val original = File(dir, "${stem}_$ORIGINAL.png")
        if (!ImageUtil.write(original, frame)) {
            original.delete()
            throw IOException("could not write ${original.path}")
        }
        if (!boxes.isNullOrEmpty()) {
            val boxed = drawBoxes(frame, boxes)
            try {
                ImageUtil.write(File(dir, "${stem}_$BOXED.png"), boxed)
            } finally {
                boxed.release()
            }
        }
        return original
    }

    /** ASCII part of [text] (OpenCV's Hershey fonts only draw ASCII). */
    fun asciiLabel(text: String?): String = text.orEmpty().filter { it in ' '..'~' }.trim()

    /** Label drawn under box [index]: `#<n> <ascii text>_<confidence %>` (ok-script draws `<name>_<conf>`). */
    fun boxLabel(index: Int, box: Box): String {
        val sb = StringBuilder("#").append(index + 1)
        val ascii = asciiLabel(box.name)
        if (ascii.isNotEmpty()) sb.append(' ').append(ascii)
        if (box.confidence > 0) sb.append('_').append((box.confidence * 100).roundToInt())
        return sb.toString()
    }

    private val BOX_COLOR = Scalar(60.0, 60.0, 255.0)
    private val OUTLINE = Scalar(0.0, 0.0, 0.0)

    /** Copy of [frame] with red rectangles and their labels below them. Caller releases the result. */
    fun drawBoxes(frame: Mat, boxes: List<Box>): Mat {
        val out = frame.clone()
        val scale = max(0.5, frame.rows() / 1080.0 * 0.8)
        val thick = max(1, (frame.rows() / 1080.0 * 2).roundToInt())
        for ((i, b) in boxes.withIndex()) {
            if (b.width <= 0 || b.height <= 0) continue
            Imgproc.rectangle(out, Point(b.x.toDouble(), b.y.toDouble()), Point(b.right.toDouble(), b.bottom.toDouble()), BOX_COLOR, thick)
            val label = boxLabel(i, b)
            val origin = Point(b.x.toDouble(), (b.bottom + 8 + 22 * scale).coerceAtMost(frame.rows() - 4.0))
            Imgproc.putText(out, label, origin, Imgproc.FONT_HERSHEY_SIMPLEX, scale, OUTLINE, thick + 2, Imgproc.LINE_AA)
            Imgproc.putText(out, label, origin, Imgproc.FONT_HERSHEY_SIMPLEX, scale, BOX_COLOR, thick, Imgproc.LINE_AA)
        }
        return out
    }

    /** One saved screenshot: `files` maps [ORIGINAL]/[BOXED] to paths relative to the screenshots folder. */
    data class Shot(val stem: String, val time: Long, val files: Map<String, String>) {
        /** Sub folder (`log`, `script`…) or "". */
        val folder: String get() = stem.substringBeforeLast('/', "")
        val title: String get() = title(stem.substringAfterLast('/'))
        fun path(kind: String = BOXED): String = files[kind] ?: files[ORIGINAL] ?: files.values.first()
    }

    /** The name without the time prefix (ok-script `Shot.title`). */
    fun title(stem: String): String = TIME_PREFIX.replace(stem, "").ifEmpty { stem }

    /** Screenshots in [folder] and its sub folders, newest first, pairing `_original` and `_boxed` files. */
    fun list(folder: File, limit: Int = MAX_SHOTS): List<Shot> {
        if (!folder.isDirectory) return emptyList()
        val shots = LinkedHashMap<String, Pair<Long, MutableMap<String, String>>>()
        folder.walkTopDown().maxDepth(6).filter { it.isFile && it.name.lowercase().endsWith(".png") }.forEach { f ->
            val rel = f.relativeTo(folder).invariantSeparatorsPath
            var stem = rel.dropLast(4)
            var kind = ORIGINAL
            for (s in SUFFIXES) if (stem.endsWith("_$s")) {
                stem = stem.dropLast(s.length + 1); kind = s; break
            }
            val mtime = f.lastModified()
            val cur = shots[stem]
            if (cur == null) shots[stem] = mtime to mutableMapOf(kind to rel)
            else {
                cur.second[kind] = rel
                if (mtime > cur.first) shots[stem] = mtime to cur.second
            }
        }
        return shots.map { (stem, v) -> Shot(stem, v.first, v.second.toMap()) }
            .sortedWith(compareByDescending<Shot> { it.time }.thenByDescending { it.stem.substringAfterLast('/') })
            .take(limit.coerceAtLeast(0))
    }

    /** [relative] (as returned by [list]) resolved inside [folder]; rejects anything that escapes it or is not a PNG. */
    fun resolve(folder: File, relative: String?): File {
        val rel = relative?.replace('\\', '/')?.trim().orEmpty()
        if (rel.isEmpty()) throw IllegalArgumentException("missing file")
        if (rel.startsWith("/") || rel.split('/').any { it == ".." } || !rel.lowercase().endsWith(".png"))
            throw IllegalArgumentException("Invalid screenshot path: $rel")
        val base = folder.canonicalFile
        val file = File(base, rel).canonicalFile
        if (!file.path.startsWith(base.path + File.separator)) throw IllegalArgumentException("Invalid screenshot path: $rel")
        return file
    }
}
