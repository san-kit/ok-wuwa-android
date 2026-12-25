package com.okww.engine.script

import com.okww.engine.core.FeatureSet
import com.okww.engine.core.ImageUtil
import com.okww.engine.core.Log
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import org.opencv.core.Mat
import org.opencv.imgproc.Imgproc
import java.io.File
import java.util.Base64

/**
 * `templates.*` IPC commands: the app's Templates page (port of ok-script's TemplateTab + MarkUpWindow storage).
 * [frame] returns the latest capture (caller releases it) or null.
 */
class TemplateCommands(
    val store: TemplateStore,
    /** Export folder of [TemplateStore.generateTemplates] (`<data>/ok_tasks/assets/templates`). */
    val targetDir: File,
    private val featureSet: FeatureSet,
    /** Applied to a screenshot (in place) before it is saved: the screenshot blur areas (save_template_screenshot). */
    private val processor: (Mat) -> Unit = {},
    private val frame: () -> Mat?,
) {
    private val tag = "Templates"
    private val ok: JsonElement = JsonObject(emptyMap())

    fun handle(cmd: String, args: JsonObject): JsonElement = when (cmd) {
        "list" -> {
            val images = store.listImages()
            buildJsonObject {
                put("dir", store.folder.path)
                put("target", targetDir.path)
                put("images", JsonArray(images.map { i ->
                    buildJsonObject {
                        put("file", i.file); put("width", i.width); put("height", i.height)
                        // ok-script sorts by mtime too; screenshots are never rewritten, so this is the creation time
                        put("created", i.modified)
                        put("categories", JsonArray(i.categories.map { JsonPrimitive(it) }))
                    }
                }))
                put("categories", JsonArray(images.flatMap { it.categories }.distinct().sorted().map { JsonPrimitive(it) }))
            }
        }
        "screenshot" -> {
            val f = frame() ?: throw IllegalStateException("no frame")
            val file = try {
                processor(f)
                store.saveFrame(f)
            } finally {
                f.release()
            }
            Log.i(tag, "template screenshot saved: ${file.name}")
            buildJsonObject { put("file", file.name) }
        }
        "image" -> {
            val file = store.imageFile(args.str("file"))
            if (!file.isFile) throw IllegalArgumentException("Template not found")
            val maxWidth = args.int("maxWidth") ?: 0
            if (maxWidth > 0) {
                val m = ImageUtil.decode(file.readBytes())
                if (m.empty()) throw IllegalArgumentException("Could not read image ${file.name}")
                try {
                    val scaled = if (m.cols() > maxWidth)
                        ImageUtil.resize(m, maxWidth, maxOf(1, (m.rows() * maxWidth.toDouble() / m.cols()).toInt()), Imgproc.INTER_AREA)
                    else m
                    try {
                        buildJsonObject {
                            put("jpeg", Base64.getEncoder().encodeToString(ImageUtil.encodeJpeg(scaled, args.int("quality") ?: 80)))
                            put("width", scaled.cols()); put("height", scaled.rows())
                            put("imageWidth", m.cols()); put("imageHeight", m.rows())
                        }
                    } finally {
                        if (scaled !== m) scaled.release()
                    }
                } finally {
                    m.release()
                }
            } else {
                val bytes = file.readBytes()
                val png = if (file.name.lowercase().endsWith(".png")) bytes else {
                    val m = ImageUtil.decode(bytes)
                    try { ImageUtil.encodePng(m) } finally { m.release() }
                }
                val (w, h) = TemplateStore.dimensions(file)
                buildJsonObject {
                    put("png", Base64.getEncoder().encodeToString(png))
                    put("width", w); put("height", h); put("imageWidth", w); put("imageHeight", h)
                }
            }
        }
        "annotations" -> {
            val a = store.annotationsFor(args.str("file") ?: throw IllegalArgumentException("missing file"))
            annotationsJson(a)
        }
        "setAnnotations" -> {
            val file = args.str("file") ?: throw IllegalArgumentException("missing file")
            val list = (args["annotations"] as? JsonArray ?: throw IllegalArgumentException("missing annotations")).map { e ->
                val o = e as? JsonObject ?: throw IllegalArgumentException("Invalid annotations")
                TemplateStore.Annotation(
                    o.str("name").orEmpty(),
                    o.dbl("x") ?: throw IllegalArgumentException("Invalid bounding box"),
                    o.dbl("y") ?: throw IllegalArgumentException("Invalid bounding box"),
                    o.dbl("width") ?: throw IllegalArgumentException("Invalid bounding box"),
                    o.dbl("height") ?: throw IllegalArgumentException("Invalid bounding box"),
                )
            }
            annotationsJson(store.replaceAnnotations(file, list))
        }
        "delete" -> {
            val file = args.str("file") ?: throw IllegalArgumentException("missing file")
            store.deleteImage(file)
            Log.i(tag, "template image deleted: $file")
            ok
        }
        "generate" -> {
            if (store.load().annotations.isEmpty()) throw IllegalStateException("No annotations to save.")
            val r = store.generateTemplates(targetDir)
            // reload both the app's and the custom-script template sources (ok-script: feature_set.process_data())
            featureSet.reload()
            Log.i(tag, "generated ${r.count} template crops into ${r.folder.path}")
            buildJsonObject {
                put("target", r.folder.path)
                put("count", r.count)
                put("files", JsonArray(r.files.map { JsonPrimitive(it) }))
            }
        }
        else -> throw IllegalArgumentException("unknown command templates.$cmd")
    }

    private fun annotationsJson(a: TemplateStore.ImageAnnotations) = buildJsonObject {
        put("file", a.file); put("width", a.width); put("height", a.height)
        put("annotations", JsonArray(a.annotations.map {
            buildJsonObject { put("name", it.name); put("x", it.x); put("y", it.y); put("width", it.width); put("height", it.height) }
        }))
        put("owners", buildJsonObject { store.categoryOwners().forEach { (k, v) -> put(k, v) } })
    }

    private fun JsonObject.str(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull
    private fun JsonObject.int(k: String) = (this[k] as? JsonPrimitive)?.intOrNull
    private fun JsonObject.dbl(k: String) = (this[k] as? JsonPrimitive)?.doubleOrNull
}
