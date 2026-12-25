package com.okww.engine.script

import com.okww.engine.core.FeatureSet
import com.okww.engine.core.ImageUtil
import com.okww.engine.core.pyRound
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put
import org.opencv.core.Core
import org.opencv.core.Mat
import org.opencv.core.Rect
import org.opencv.core.Scalar
import org.opencv.imgproc.Imgproc
import java.io.DataInputStream
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * Port of ok-script's `CocoTemplateStore` (ok/core/template_store.py) plus `generate_templates`
 * (ok/feature/FeatureSet.py): the data behind the app's Templates page.
 *
 * Template screenshots live in [folder] (`<data>/ok_templates`) next to a COCO json (`coco_annotations.json`) that
 * stays compatible with ok-script: `images {id, file_name, width, height}`, `annotations {id, image_id, category_id,
 * bbox [x, y, w, h], area, iscrowd}`, `categories {id, name, supercategory}`. Unknown keys are preserved.
 * [generateTemplates] exports every box as a split crop `{name}_{W}x{H}_{x}_{y}.png` (by default into
 * `<data>/ok_tasks/assets/templates`), which the engine's FeatureSet reads so custom scripts can `find_one('name')`.
 *
 * Not ported: the obsolete "Compress" export (`compress_copy_coco`), exporting into the app's own `assets`
 * (desktop developer option), Python `LabelEnum` generation, `ok_import` packages, PNG metadata on crops and
 * `screenshot_processor` (ok-wuthering-waves defines none). The blur areas are applied by [TemplateCommands].
 */
class TemplateStore(folder: File, cocoName: String = "coco_annotations.json") {
    val folder: File = folder.absoluteFile.normalize().apply { mkdirs() }
    val cocoFile = File(this.folder, cocoName)
    private val lock = Any()

    /** Mutable COCO document; entries are JSON objects so unknown keys survive a round trip. */
    class Coco(
        val images: MutableList<JsonObject> = ArrayList(),
        val annotations: MutableList<JsonObject> = ArrayList(),
        val categories: MutableList<JsonObject> = ArrayList(),
    )

    data class ImageInfo(val file: String, val width: Int, val height: Int, val modified: Long, val categories: List<String>)
    data class Annotation(val name: String, val x: Double, val y: Double, val width: Double, val height: Double)
    data class ImageAnnotations(val file: String, val width: Int, val height: Int, val annotations: List<Annotation>)
    data class GenerateResult(val folder: File, val count: Int, val files: List<String>)

    // ------------------------------------------------------------------ paths

    /** A file directly inside [folder] with an image extension (rejects `../x`, `a/b`, `.json`, ...). */
    fun imageFile(name: String?): File {
        val safe = File((name ?: "").replace('\\', '/')).name
        if (safe.isEmpty() || safe != (name ?: "").trim() || safe.startsWith(".") || extension(safe) !in EXTENSIONS)
            throw IllegalArgumentException("Invalid template image")
        val f = File(folder, safe).absoluteFile.normalize()
        if (f.parentFile != folder) throw IllegalArgumentException("Invalid template path")
        return f
    }

    private fun existingImage(name: String?): File = imageFile(name).also {
        if (!it.isFile) throw IllegalArgumentException("Template not found")
    }

    // ------------------------------------------------------------------ load / save

    fun load(): Coco = synchronized(lock) {
        if (!cocoFile.isFile) return Coco()
        val root = try {
            json.parseToJsonElement(cocoFile.readText()) as? JsonObject
        } catch (_: Exception) {
            null
        } ?: return Coco()
        fun list(k: String) = (root[k] as? JsonArray)?.mapNotNull { it as? JsonObject }?.toMutableList() ?: ArrayList()
        Coco(list("images"), list("annotations"), list("categories"))
    }

    /** Sorts every list by id and atomically replaces the json (temp file + rename). */
    fun save(data: Coco): Coco = synchronized(lock) {
        val normalized = Coco(
            data.images.sortedBy { it.id() }.toMutableList(),
            data.annotations.sortedBy { it.id() }.toMutableList(),
            data.categories.sortedBy { it.id() }.toMutableList(),
        )
        val root = buildJsonObject {
            put("images", JsonArray(normalized.images))
            put("annotations", JsonArray(normalized.annotations))
            put("categories", JsonArray(normalized.categories))
        }
        val tmp = File.createTempFile(".coco-", ".json", folder)
        try {
            tmp.writeText(json.encodeToString(JsonElement.serializer(), root))
            Files.move(tmp.toPath(), cocoFile.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } finally {
            tmp.delete()
        }
        normalized
    }

    private fun imageEntry(data: Coco, file: File): JsonObject? {
        val key = filenameKey(file.name)
        return data.images.firstOrNull { filenameKey(it.str("file_name")) == key }
    }

    /** The COCO image entry of [file], created (with its pixel size) when missing. */
    private fun ensureImage(data: Coco, file: File): JsonObject {
        imageEntry(data, file)?.let { return it }
        val (w, h) = dimensions(file)
        val entry = buildJsonObject {
            put("id", nextId(data.images)); put("file_name", file.name); put("width", w); put("height", h)
        }
        data.images += entry
        return entry
    }

    // ------------------------------------------------------------------ queries

    /** All images in the folder, newest first, with the feature names marked on each. */
    fun listImages(): List<ImageInfo> = synchronized(lock) {
        val data = load()
        val categories = data.categories.associate { it.id() to it.str("name").orEmpty() }
        val byKey = data.images.associateBy { filenameKey(it.str("file_name")) }
        val byImage = HashMap<Long, MutableList<String>>()
        for (a in data.annotations) {
            val name = categories[a.long("category_id")].orEmpty()
            val list = byImage.getOrPut(a.long("image_id")) { ArrayList() }
            if (name.isNotEmpty() && name !in list) list += name
        }
        val files = folder.listFiles()?.filter { it.isFile && !it.name.startsWith(".") && extension(it.name) in EXTENSIONS }.orEmpty()
        files.map { f -> f to f.lastModified() }.sortedWith(compareByDescending<Pair<File, Long>> { it.second }.thenByDescending { it.first.name })
            .map { (f, mtime) ->
                val entry = byKey[filenameKey(f.name)]
                var w = entry?.long("width")?.toInt() ?: 0
                var h = entry?.long("height")?.toInt() ?: 0
                if (w <= 0 || h <= 0) dimensions(f).let { w = it.first; h = it.second }
                ImageInfo(f.name, w, h, mtime, entry?.let { byImage[it.id()] }.orEmpty())
            }
    }

    /** Every feature name and the image it is marked on (a name may only be used by one image). */
    fun categoryOwners(): Map<String, String> = synchronized(lock) {
        val data = load()
        val categories = data.categories.associate { it.id() to it.str("name").orEmpty() }
        val images = data.images.associate { it.id() to it.str("file_name").orEmpty() }
        val out = LinkedHashMap<String, String>()
        for (a in data.annotations) {
            val name = categories[a.long("category_id")].orEmpty()
            if (name.isNotEmpty()) out.putIfAbsent(name, images[a.long("image_id")].orEmpty())
        }
        out.toSortedMap()
    }

    fun annotationsFor(name: String): ImageAnnotations = synchronized(lock) {
        val file = existingImage(name)
        val data = load()
        val image = imageEntry(data, file)
        var w = image?.long("width")?.toInt() ?: 0
        var h = image?.long("height")?.toInt() ?: 0
        if (w <= 0 || h <= 0) dimensions(file).let { w = it.first; h = it.second }
        val categories = data.categories.associate { it.id() to it.str("name").orEmpty() }
        val list = if (image == null) emptyList() else data.annotations.filter { it.long("image_id") == image.id() }.map { a ->
            val b = a.bbox() ?: doubleArrayOf(0.0, 0.0, 0.0, 0.0)
            Annotation(categories[a.long("category_id")].orEmpty(), b[0], b[1], b[2], b[3])
        }
        ImageAnnotations(file.name, w, h, list)
    }

    // ------------------------------------------------------------------ mutations

    /**
     * Replaces the boxes of one image (ok-script `replace_annotations` + MarkUpWindow's name validation): names are
     * required, filename-safe and unique over all images; boxes are clamped to the image. Categories are created on
     * demand and unused ones dropped.
     */
    fun replaceAnnotations(name: String, annotations: List<Annotation>): ImageAnnotations = synchronized(lock) {
        val file = existingImage(name)
        val data = load()
        val image = ensureImage(data, file)
        val imageId = image.id()
        val width = maxOf(0L, image.long("width")).toDouble()
        val height = maxOf(0L, image.long("height")).toDouble()

        val categoryName = data.categories.associate { it.id() to it.str("name").orEmpty() }
        val imageName = data.images.associate { it.id() to it.str("file_name").orEmpty() }
        val owners = HashMap<String, String>()
        for (a in data.annotations) {
            if (a.long("image_id") == imageId) continue
            val n = categoryName[a.long("category_id")].orEmpty()
            if (n.isNotEmpty()) owners.putIfAbsent(n, imageName[a.long("image_id")].orEmpty())
        }
        val seen = HashSet<String>()
        for (a in annotations) {
            val n = a.name.trim()
            validateName(n)
            owners[n]?.let { throw IllegalArgumentException("Already exists in '$it'") }
            if (!seen.add(n)) throw IllegalArgumentException("Already exists in '${file.name}'")
        }

        data.annotations.removeAll { it.long("image_id") == imageId }
        val categories = data.categories.associateBy { it.str("name").orEmpty() }.toMutableMap()
        var nextCategory = nextId(data.categories)
        var nextAnnotation = nextId(data.annotations)
        for (a in annotations) {
            val n = a.name.trim()
            if (listOf(a.x, a.y, a.width, a.height).any { !it.isFinite() }) throw IllegalArgumentException("Invalid bounding box")
            val x = if (width > 0) a.x.coerceIn(0.0, width) else maxOf(0.0, a.x)
            val y = if (height > 0) a.y.coerceIn(0.0, height) else maxOf(0.0, a.y)
            var bw = maxOf(0.0, a.width)
            var bh = maxOf(0.0, a.height)
            if (width > 0) bw = minOf(bw, width - x)
            if (height > 0) bh = minOf(bh, height - y)
            if (bw < 1 || bh < 1) throw IllegalArgumentException("Invalid bounding box for '$n'")
            val category = categories.getOrPut(n) {
                buildJsonObject { put("id", nextCategory++); put("name", n); put("supercategory", "") }.also { data.categories += it }
            }
            data.annotations += buildJsonObject {
                put("id", nextAnnotation++)
                put("image_id", imageId)
                put("category_id", category.id())
                put("bbox", JsonArray(listOf(x, y, bw, bh).map { JsonPrimitive(it) }))
                put("area", bw * bh)
                put("iscrowd", 0)
            }
        }
        cleanupCategories(data)
        save(data)
        annotationsFor(file.name)
    }

    /** Deletes the image file and its COCO image/annotations (+ categories nobody uses any more). */
    fun deleteImage(name: String) = synchronized(lock) {
        val file = existingImage(name)
        val data = load()
        val key = filenameKey(file.name)
        val ids = data.images.filter { filenameKey(it.str("file_name")) == key }.map { it.id() }.toSet()
        if (!file.delete()) throw IllegalStateException("Could not delete ${file.name}")
        data.images.removeAll { it.id() in ids }
        data.annotations.removeAll { it.long("image_id") in ids }
        cleanupCategories(data)
        save(data)
    }

    /** Smallest free `N.png` (numeric stems used by files or COCO entries are taken). */
    fun nextImageName(): String = synchronized(lock) {
        val used = HashSet<Long>()
        folder.listFiles()?.forEach { f ->
            if (extension(f.name) in EXTENSIONS) f.nameWithoutExtension.toLongOrNull()?.takeIf { f.nameWithoutExtension.all(Char::isDigit) }?.let(used::add)
        }
        for (img in load().images) {
            val stem = File(img.str("file_name").orEmpty().replace('\\', '/')).nameWithoutExtension
            if (stem.isNotEmpty() && stem.all(Char::isDigit)) stem.toLongOrNull()?.let(used::add)
        }
        var i = 0L
        while (i in used) i++
        "$i.png"
    }

    /** Saves a BGR(A) frame as the next `N.png` and registers it in the COCO json. */
    fun saveFrame(frame: Mat): File = synchronized(lock) {
        val file = imageFile(nextImageName())
        val bgr = if (frame.channels() == 4) Mat().also { Imgproc.cvtColor(frame, it, Imgproc.COLOR_BGRA2BGR) } else frame
        try {
            writeAtomically(file, ImageUtil.encodePng(bgr))
        } finally {
            if (bgr !== frame) bgr.release()
        }
        val data = load()
        ensureImage(data, file)
        save(data)
        file
    }

    // ------------------------------------------------------------------ export

    /**
     * Port of `generate_templates`: every annotation becomes a crop `{name}_{W}x{H}_{x}_{y}.png` in [target]
     * (W x H = the source screenshot size). `box_*` features are exported as white crops (only their position
     * matters). A name marked twice with a different box fails with "Multiple boxes found for category"; filenames
     * that collide case-insensitively fail too. Crops are staged first, then moved into place, and crop files from
     * an earlier export that are no longer produced are removed. Other files in [target] are left alone.
     */
    fun generateTemplates(target: File): GenerateResult = synchronized(lock) {
        val data = load()
        val images = data.images.associateBy { it.id() }
        val categories = data.categories.associate { it.id() to it.str("name").orEmpty() }
        val output = target.absoluteFile.normalize().apply { mkdirs() }
        if (!output.isDirectory) throw IllegalStateException("Cannot create ${output.path}")
        val existing = output.listFiles()?.filter { it.isFile && FeatureSet.CROP_REGEX.matches(it.name) }.orEmpty()
        val stage = Files.createTempDirectory(output.toPath(), ".ok-stage-").toFile()
        try {
            val seen = HashMap<String, Pair<String, Mat>>()
            val filenames = LinkedHashSet<String>()
            val written = ArrayList<String>()
            var sourcePath: File? = null
            var source: Mat? = null
            try {
                for (ann in data.annotations) {
                    val info = images[ann.long("image_id")]
                        ?: throw IllegalArgumentException("Image ${ann.long("image_id")} of annotation ${ann.id()} not found")
                    val name = categories[ann.long("category_id")].orEmpty()
                    val path = File(folder, File(info.str("file_name").orEmpty().replace('\\', '/')).name)
                    if (path != sourcePath) {
                        source?.release()
                        source = if (path.isFile) ImageUtil.decode(path.readBytes()) else Mat()
                        sourcePath = path
                    }
                    val image = source!!
                    if (image.empty()) throw IllegalArgumentException("Could not read image ${path.name}")
                    val ih = image.rows()
                    val iw = image.cols()
                    val b = ann.bbox() ?: throw IllegalArgumentException("Invalid feature geometry for '$name'")
                    if (b.any { !it.isFinite() }) throw IllegalArgumentException("Invalid feature geometry for '$name'")
                    val x1 = pyRound(b[0])
                    val y1 = pyRound(b[1])
                    val x2 = pyRound(b[0] + b[2])
                    val y2 = pyRound(b[1] + b[3])
                    if (name.isEmpty() || x1 < 0 || y1 < 0 || x2 > iw || y2 > ih || x2 <= x1 || y2 <= y1)
                        throw IllegalArgumentException("Invalid feature geometry or name for '$name'")
                    val filename = cropFilename(name, iw, ih, x1, y1)
                    val crop: Mat = if (name.startsWith("box_")) {
                        Mat(y2 - y1, x2 - x1, image.type(), Scalar.all(255.0))
                    } else {
                        val view = image.submat(Rect(x1, y1, x2 - x1, y2 - y1))
                        view.clone().also { view.release() }
                    }
                    val prior = seen[name]
                    if (prior != null) {
                        val same = prior.first == filename && matEquals(prior.second, crop)
                        crop.release()
                        if (same) continue
                        throw IllegalArgumentException("Multiple boxes found for category $name")
                    }
                    if (!filenames.add(filename.lowercase())) {
                        crop.release()
                        throw IllegalArgumentException("Feature filename collision for '$name'")
                    }
                    seen[name] = filename to crop
                    File(stage, filename).writeBytes(ImageUtil.encodePng(crop))
                    written += filename
                }
            } finally {
                source?.release()
                seen.values.forEach { it.second.release() }
            }
            for (f in written) {
                Files.move(File(stage, f).toPath(), File(output, f).toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            }
            for (f in existing) if (f.name.lowercase() !in filenames) f.delete()
            return GenerateResult(output, written.size, written.sorted())
        } finally {
            stage.deleteRecursively()
        }
    }

    private fun cleanupCategories(data: Coco) {
        val used = data.annotations.map { it.long("category_id") }.toSet()
        data.categories.removeAll { it.id() !in used }
    }

    companion object {
        val EXTENSIONS = setOf("png", "jpg", "jpeg", "bmp", "webp")
        private val INVALID_CHARS = Regex("[<>:\"/\\\\|?*\\x00-\\x1f]")
        private val RESERVED = Regex("(CON|PRN|AUX|NUL|COM[1-9¹²³]|LPT[1-9¹²³])", RegexOption.IGNORE_CASE)
        private val json = Json { prettyPrint = true }

        private fun extension(name: String) = name.substringAfterLast('.', "").lowercase()
        fun filenameKey(value: String?): String = File((value ?: "").replace('\\', '/')).name.lowercase()

        /** Throws the markup editor's validation messages ("Name required", invalid characters). */
        fun validateName(name: String) {
            if (name.isBlank()) throw IllegalArgumentException("Name required")
            if (INVALID_CHARS.containsMatchIn(name)) throw IllegalArgumentException("Invalid character in '$name' (not allowed: < > : \" / \\ | ? *)")
        }

        /** ok-script `crop_filename`, validated like `_parse_crop_filename`. */
        fun cropFilename(name: String, width: Int, height: Int, x: Int, y: Int): String {
            val f = "${name}_${width}x${height}_${x}_${y}.png"
            if (!FeatureSet.CROP_REGEX.matches(f) || INVALID_CHARS.containsMatchIn(f) || RESERVED.matches(f.substringBefore('.')))
                throw IllegalArgumentException("Invalid template filename '$f'; expected <original_name>_<width>x<height>_<x>_<y>.png using filename-safe characters")
            if (width <= 0 || height <= 0 || x >= width || y >= height)
                throw IllegalArgumentException("Invalid reference resolution or position in template filename '$f'")
            return f
        }

        private fun nextId(items: List<JsonObject>): Long = (items.maxOfOrNull { it.id() } ?: 0L) + 1

        private fun JsonObject.str(k: String): String? = (this[k] as? JsonPrimitive)?.contentOrNull
        private fun JsonObject.long(k: String): Long = (this[k] as? JsonPrimitive)?.doubleOrNull?.toLong() ?: 0L
        private fun JsonObject.id(): Long = long("id")
        private fun JsonObject.bbox(): DoubleArray? {
            val a = this["bbox"] as? JsonArray ?: return null
            if (a.size != 4) return null
            val out = DoubleArray(4)
            for (i in 0 until 4) out[i] = (a[i] as? JsonPrimitive)?.doubleOrNull ?: return null
            return out
        }

        private fun matEquals(a: Mat, b: Mat): Boolean {
            if (a.size() != b.size() || a.type() != b.type()) return false
            val diff = Mat()
            Core.absdiff(a, b, diff)
            val flat = diff.reshape(1)
            val nz = Core.countNonZero(flat)
            diff.release()
            return nz == 0
        }

        private fun writeAtomically(file: File, bytes: ByteArray) {
            val tmp = File.createTempFile(".ok-template-", ".tmp", file.parentFile)
            try {
                tmp.writeBytes(bytes)
                Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            } finally {
                tmp.delete()
            }
        }

        /** Pixel size without decoding the whole image (PNG header), falling back to OpenCV. */
        fun dimensions(file: File): Pair<Int, Int> {
            try {
                DataInputStream(file.inputStream().buffered()).use { s ->
                    val sig = ByteArray(8)
                    s.readFully(sig)
                    if (sig.contentEquals(PNG_SIGNATURE)) {
                        s.readInt() // IHDR length
                        val type = ByteArray(4).also { s.readFully(it) }
                        if (String(type, Charsets.US_ASCII) == "IHDR") return s.readInt() to s.readInt()
                    }
                }
            } catch (_: Exception) {
            }
            return try {
                val m = ImageUtil.decode(file.readBytes())
                (m.cols() to m.rows()).also { m.release() }
            } catch (_: Exception) {
                0 to 0
            }
        }

        private val PNG_SIGNATURE = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
    }
}
