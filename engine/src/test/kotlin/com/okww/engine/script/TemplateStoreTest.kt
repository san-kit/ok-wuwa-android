package com.okww.engine.script

import com.okww.engine.core.DirTemplateSource
import com.okww.engine.core.FeatureSet
import com.okww.engine.core.ImageUtil
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.Rect
import org.opencv.core.Scalar
import java.io.File
import java.nio.file.Files
import java.util.Base64
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class TemplateStoreTest {
    private lateinit var dir: File
    private lateinit var store: TemplateStore
    private val target get() = File(dir, "ok_tasks/assets/templates")

    @BeforeTest
    fun setUp() {
        nu.pattern.OpenCV.loadLocally()
        dir = Files.createTempDirectory("okww-templates").toFile()
        store = TemplateStore(File(dir, "ok_templates"))
    }

    @AfterTest
    fun tearDown() {
        dir.deleteRecursively()
    }

    /** A noisy (so template matching is unambiguous) BGR frame. */
    private fun frame(w: Int = 320, h: Int = 180, seed: Double = 1.0): Mat {
        val m = Mat(h, w, CvType.CV_8UC3)
        Core.setRNGSeed(seed.toInt())
        Core.randu(m, 0.0, 255.0)
        return m
    }

    private fun ann(name: String, x: Int, y: Int, w: Int, h: Int) = TemplateStore.Annotation(name, x.toDouble(), y.toDouble(), w.toDouble(), h.toDouble())

    @Test
    fun screenshotNamingAndRoundTrip() {
        val f = frame()
        assertEquals("0.png", store.saveFrame(f).name)
        assertEquals("1.png", store.saveFrame(f).name)
        File(store.folder, "5.png").writeBytes(File(store.folder, "0.png").readBytes())
        File(store.folder, "notes.txt").writeText("x")
        assertEquals("2.png", store.nextImageName())
        store.deleteImage("0.png")
        assertEquals("0.png", store.nextImageName())

        val saved = store.replaceAnnotations("1.png", listOf(ann("btn_ok", 10, 20, 30, 40), ann("box_area", 100, 50, 60, 30)))
        assertEquals(320, saved.width)
        assertEquals(180, saved.height)
        assertEquals(listOf("btn_ok", "box_area"), saved.annotations.map { it.name })

        // COCO json is ok-script compatible and survives a reload
        val root = Json.parseToJsonElement(store.cocoFile.readText()).jsonObject
        val image = root["images"]!!.jsonArray.map { it.jsonObject }.first { it["file_name"]!!.jsonPrimitive.content == "1.png" }
        assertEquals(320, image["width"]!!.jsonPrimitive.int)
        val anns = root["annotations"]!!.jsonArray.map { it.jsonObject }
        assertEquals(2, anns.size)
        assertEquals(listOf(1, 2), anns.map { it["id"]!!.jsonPrimitive.int })
        assertTrue(anns.all { it["image_id"]!!.jsonPrimitive.int == image["id"]!!.jsonPrimitive.int })
        assertEquals(listOf(10.0, 20.0, 30.0, 40.0), anns[0]["bbox"]!!.jsonArray.map { it.jsonPrimitive.content.toDouble() })
        assertEquals(1200.0, anns[0]["area"]!!.jsonPrimitive.content.toDouble())
        assertEquals(0, anns[0]["iscrowd"]!!.jsonPrimitive.int)
        val cats = root["categories"]!!.jsonArray.map { it.jsonObject }
        assertEquals(listOf("btn_ok", "box_area"), cats.map { it["name"]!!.jsonPrimitive.content })
        assertTrue(cats.all { it.containsKey("supercategory") })

        val list = store.listImages()
        assertEquals(setOf("1.png", "5.png"), list.map { it.file }.toSet())
        assertEquals(listOf("btn_ok", "box_area"), list.first { it.file == "1.png" }.categories)
        assertEquals(320, list.first { it.file == "5.png" }.width) // not in COCO: size from the PNG header
        assertEquals(mapOf("box_area" to "1.png", "btn_ok" to "1.png"), store.categoryOwners())

        // replacing drops unused categories; delete removes the image's annotations
        store.replaceAnnotations("1.png", listOf(ann("btn_ok", 0, 0, 10, 10)))
        assertEquals(listOf("btn_ok"), store.load().categories.map { it["name"]!!.jsonPrimitive.content })
        store.deleteImage("1.png")
        assertFalse(File(store.folder, "1.png").exists())
        assertTrue(store.load().annotations.isEmpty())
        assertTrue(store.load().categories.isEmpty())
    }

    @Test
    fun setAnnotationsValidation() {
        store.saveFrame(frame()) // 0.png
        store.saveFrame(frame()) // 1.png
        store.replaceAnnotations("0.png", listOf(ann("a", 0, 0, 10, 10)))
        assertEquals("Already exists in '0.png'", assertFailsWith<IllegalArgumentException> {
            store.replaceAnnotations("1.png", listOf(ann("a", 0, 0, 10, 10)))
        }.message)
        assertEquals("Name required", assertFailsWith<IllegalArgumentException> {
            store.replaceAnnotations("1.png", listOf(ann("  ", 0, 0, 10, 10)))
        }.message)
        assertEquals("Already exists in '1.png'", assertFailsWith<IllegalArgumentException> {
            store.replaceAnnotations("1.png", listOf(ann("b", 0, 0, 10, 10), ann("b", 20, 0, 10, 10)))
        }.message)
        assertFailsWith<IllegalArgumentException> { store.replaceAnnotations("1.png", listOf(ann("x/y", 0, 0, 10, 10))) }
        assertFailsWith<IllegalArgumentException> { store.replaceAnnotations("1.png", listOf(ann("z", 400, 0, 10, 10))) }
        for (bad in listOf("../0.png", "a/0.png", "coco_annotations.json", ".x.png", "")) {
            assertFailsWith<IllegalArgumentException>(bad) { store.annotationsFor(bad) }
        }
        assertFailsWith<IllegalArgumentException> { store.annotationsFor("9.png") }
        // editing its own image keeps the name; boxes are clamped to the image
        val r = store.replaceAnnotations("0.png", listOf(ann(" a ", 300, 170, 50, 50)))
        assertEquals(TemplateStore.Annotation("a", 300.0, 170.0, 20.0, 10.0), r.annotations.single())
        // failed validation left the json untouched
        assertEquals(1, store.load().annotations.size)
    }

    @Test
    fun generateTemplatesWritesSplitCropsAndFeatureSetFindsThem() {
        val f = frame()
        store.saveFrame(f) // 0.png
        store.replaceAnnotations("0.png", listOf(ann("icon_hcenter_x", 40, 30, 24, 20), ann("box_region", 100, 100, 50, 40)))
        target.mkdirs()
        File(target, "stale_320x180_1_1.png").writeBytes(ImageUtil.encodePng(Mat(5, 5, CvType.CV_8UC3, Scalar.all(0.0))))
        File(target, "readme.txt").writeText("keep me")

        val r = store.generateTemplates(target)
        assertEquals(2, r.count)
        assertEquals(listOf("box_region_320x180_100_100.png", "icon_hcenter_x_320x180_40_30.png"), r.files)
        assertEquals(setOf("box_region_320x180_100_100.png", "icon_hcenter_x_320x180_40_30.png", "readme.txt"),
            target.listFiles()!!.map { it.name }.toSet())

        val crop = ImageUtil.read(File(target, "icon_hcenter_x_320x180_40_30.png").path)
        val expected = f.submat(Rect(40, 30, 24, 20))
        val diff = Mat()
        Core.absdiff(crop, expected, diff)
        assertEquals(0, Core.countNonZero(diff.reshape(1)))
        val white = ImageUtil.read(File(target, "box_region_320x180_100_100.png").path)
        assertEquals(50, white.cols())
        assertEquals(40, white.rows())
        assertEquals(255.0, Core.minMaxLoc(white.reshape(1)).minVal)

        // FeatureSet (custom-script source) finds the generated template in the source image
        val fs = FeatureSet(listOf(DirTemplateSource(File(dir, "builtin")), DirTemplateSource(target, lenient = true, overrides = false)))
        val found = fs.findFeature(f, listOf("icon_hcenter_x"))
        assertEquals(1, found.size)
        assertEquals(40, found[0].x)
        assertEquals(30, found[0].y)
        assertNotNull(fs.getBox("box_region"))
    }

    @Test
    fun generateTemplatesErrors() {
        store.saveFrame(frame()) // 0.png
        store.saveFrame(frame(seed = 2.0)) // 1.png
        store.replaceAnnotations("0.png", listOf(ann("dup", 0, 0, 10, 10)))
        // a second box for the same category (only possible by editing the json, like ok-script)
        val data = store.load()
        val second = data.images.first { it["file_name"]!!.jsonPrimitive.content == "1.png" }
        data.annotations += buildJsonObject {
            put("id", 99); put("image_id", second["id"]!!.jsonPrimitive.int)
            put("category_id", data.categories.single()["id"]!!.jsonPrimitive.int)
            put("bbox", buildJsonArray { add(kotlinx.serialization.json.JsonPrimitive(5)); add(kotlinx.serialization.json.JsonPrimitive(5)); add(kotlinx.serialization.json.JsonPrimitive(10)); add(kotlinx.serialization.json.JsonPrimitive(10)) })
            put("area", 100); put("iscrowd", 0)
        }
        store.save(data)
        target.mkdirs()
        val old = File(target, "old_320x180_0_0.png").apply { writeText("x") }
        assertEquals("Multiple boxes found for category dup", assertFailsWith<IllegalArgumentException> { store.generateTemplates(target) }.message)
        assertTrue(old.exists(), "a failed export leaves the target untouched")
        assertEquals(listOf("old_320x180_0_0.png"), target.list()!!.toList())
    }

    @Test
    fun ipcCommands() {
        var current: Mat? = null
        val fs = FeatureSet(listOf(DirTemplateSource(target, lenient = true, overrides = false)))
        val cmds = TemplateCommands(store, target, fs) { current?.clone() }
        assertEquals("no frame", assertFailsWith<IllegalStateException> { cmds.handle("screenshot", JsonObject(emptyMap())) }.message)
        val f = frame()
        current = f
        assertEquals("0.png", cmds.handle("screenshot", JsonObject(emptyMap())).jsonObject["file"]!!.jsonPrimitive.content)

        val thumb = cmds.handle("image", buildJsonObject { put("file", "0.png"); put("maxWidth", 160) }).jsonObject
        assertEquals(160, thumb["width"]!!.jsonPrimitive.int)
        assertEquals(90, thumb["height"]!!.jsonPrimitive.int)
        assertTrue(ImageUtil.decode(Base64.getDecoder().decode(thumb["jpeg"]!!.jsonPrimitive.content)).cols() == 160)
        val full = cmds.handle("image", buildJsonObject { put("file", "0.png") }).jsonObject
        assertEquals(320, ImageUtil.decode(Base64.getDecoder().decode(full["png"]!!.jsonPrimitive.content)).cols())

        cmds.handle("setAnnotations", buildJsonObject {
            put("file", "0.png")
            put("annotations", buildJsonArray {
                add(buildJsonObject { put("name", "target"); put("x", 60); put("y", 70); put("width", 30); put("height", 25) })
            })
        })
        val a = cmds.handle("annotations", buildJsonObject { put("file", "0.png") }).jsonObject
        assertEquals("target", a["annotations"]!!.jsonArray.single().jsonObject["name"]!!.jsonPrimitive.content)
        val list = cmds.handle("list", JsonObject(emptyMap())).jsonObject
        assertEquals(listOf("target"), list["categories"]!!.jsonArray.map { it.jsonPrimitive.content })

        assertFalse(fs.featureExists("target"))
        val g = cmds.handle("generate", JsonObject(emptyMap())).jsonObject
        assertEquals(1, g["count"]!!.jsonPrimitive.int)
        assertTrue(fs.featureExists("target"))
        assertEquals(60, fs.findFeature(f, listOf("target")).single().x)

        cmds.handle("delete", buildJsonObject { put("file", "0.png") })
        assertTrue(cmds.handle("list", JsonObject(emptyMap())).jsonObject["images"]!!.jsonArray.isEmpty())
        assertEquals("No annotations to save.", assertFailsWith<IllegalStateException> { cmds.handle("generate", JsonObject(emptyMap())) }.message)
    }

    @Test
    fun userTemplatesNeverOverrideBuiltinsAndStrayFilesAreSkipped() {
        val builtin = File(dir, "builtin").apply { mkdirs() }
        val small = Mat(4, 4, CvType.CV_8UC3, Scalar.all(10.0))
        File(builtin, "same_320x180_1_1.png").writeBytes(ImageUtil.encodePng(small))
        target.mkdirs()
        File(target, "same_320x180_50_50.png").writeBytes(ImageUtil.encodePng(small))
        File(target, "not a template.png").writeText("junk")
        val fs = FeatureSet(listOf(DirTemplateSource(builtin), DirTemplateSource(target, lenient = true, overrides = false)))
        fs.checkSize(320, 180)
        assertEquals(1, fs.getBox("same")!!.x)
        // a missing folder is harmless
        assertTrue(FeatureSet(listOf(DirTemplateSource(File(dir, "missing"), lenient = true))).allNames().isEmpty())
    }
}
