package com.okww.engine.ww

import com.okww.engine.core.Feature
import com.okww.engine.ww.task.isolateGuaStrokes
import org.opencv.core.Core
import org.opencv.core.Mat
import org.opencv.imgcodecs.Imgcodecs
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** WWGame.processFeature against src/task/process_feature.py: the templates get the same preprocessing as upstream. */
class ProcessFeatureTest {
    init {
        nu.pattern.OpenCV.loadLocally()
    }

    private fun template(prefix: String): Mat {
        val f = File("../app/src/main/assets/templates").takeIf { it.isDirectory } ?: File("app/src/main/assets/templates")
        val file = f.listFiles()!!.single { it.name.startsWith(prefix + "_") && it.name.removePrefix(prefix + "_").first().isDigit() }
        return Imgcodecs.imread(file.path)
    }

    private fun processed(name: String): Mat {
        val feature = Feature(template(name), 0, 0, 1.0)
        WWGame.processFeature(name, feature)
        return feature.mat
    }

    private fun sameAs(a: Mat, b: Mat): Boolean {
        if (a.size() != b.size() || a.type() != b.type()) return false
        val d = Mat()
        Core.absdiff(a, b, d)
        return Core.countNonZero(if (d.channels() == 1) d else d.reshape(1)) == 0
    }

    @Test
    fun doulingTemplatesAreIsolatedLikeTheFrame() {
        for (name in listOf("douling_gen", "douling_zhen")) {
            val out = processed(name)
            assertEquals(1, out.channels(), "$name is single channel after processing")
            assertTrue(sameAs(out, isolateGuaStrokes(template(name))), "$name: isolate_gua_strokes like upstream")
        }
    }

    @Test
    fun otherTemplatesStayAsTheyAre() {
        val raw = template("douling_heavy")
        assertTrue(sameAs(processed("douling_heavy"), raw), "a template without a branch in process_feature is unchanged")
    }
}
