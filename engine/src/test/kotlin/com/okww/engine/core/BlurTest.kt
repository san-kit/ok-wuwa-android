package com.okww.engine.core

import com.okww.engine.ww.WWGame
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.Scalar
import org.opencv.imgcodecs.Imgcodecs
import org.opencv.imgproc.Imgproc
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BlurTest {
    init {
        nu.pattern.OpenCV.loadLocally()
    }

    /** A dark frame with white "UID" text where the phone HUD shows it (x 2093-2257, y 1053-1067). */
    private fun frame(): Mat {
        val f = Mat(1080, 2376, CvType.CV_8UC3, Scalar(40.0, 60.0, 80.0))
        Imgproc.putText(f, "User ID: 123456789", org.opencv.core.Point(2095.0, 1066.0), Imgproc.FONT_HERSHEY_SIMPLEX, 0.5, Scalar(255.0, 255.0, 255.0), 1)
        return f
    }

    private fun whiteFraction(m: Mat): Double {
        val g = Mat()
        Imgproc.cvtColor(m, g, Imgproc.COLOR_BGR2GRAY)
        val w = Mat()
        Core.compare(g, Scalar(200.0), w, Core.CMP_GT)
        return Core.countNonZero(w).toDouble() / (m.rows() * m.cols()).also { g.release(); w.release() }
    }

    @Test
    fun uidAreaCoversTheText() {
        val r = Blur.rects(WWGame::blurArea, 2376, 1080).single()
        assertTrue(r.x <= 2093 && r.x + r.width >= 2258, "x $r")
        assertTrue(r.y <= 1053 && r.y + r.height >= 1068, "y $r")
        assertTrue(r.x + r.width <= 2376 && r.y + r.height <= 1080)
    }

    @Test
    fun patchesHideTheText() {
        val f = frame()
        val rects = Blur.rects(WWGame::blurArea, f.cols(), f.rows())
        val region = f.submat(rects[0])
        assertTrue(whiteFraction(region) > 0.02, "test text drawn")
        for (alg in listOf(Blur.INPAINT_ALGORITHM, Blur.BLUR_ALGORITHM)) {
            val p = Blur.makePatches(f, rects, alg).single()
            assertEquals(rects[0].width, p.mat.cols())
            assertEquals(rects[0].height, p.mat.rows())
            assertTrue(whiteFraction(p.mat) < 0.002, "$alg leaves text: ${whiteFraction(p.mat)}")
            // same result from a crop placed with an offset (the processor copies only the area around the boxes)
            val crop = f.submat(rects[0].y - 10, f.rows(), rects[0].x - 10, f.cols()).clone()
            val q = Blur.makePatches(crop, rects, alg, rects[0].x - 10, rects[0].y - 10).single()
            assertFalse(Blur.patchesChanged(listOf(p), listOf(q)), "$alg crop result differs")
            if (System.getProperty("okww.blur.dump") != null) {
                val out = f.clone()
                p.mat.copyTo(out.submat(rects[0]))
                Imgcodecs.imwrite(File(System.getProperty("okww.blur.dump"), "blur_$alg.png").path, out.submat(1000, 1080, 1900, 2376))
            }
        }
    }

    @Test
    fun changeDetection() {
        val a = Mat(20, 100, CvType.CV_8UC3, Scalar(50.0, 50.0, 50.0))
        val b = a.clone()
        val pa = listOf(Blur.Patch(0, 0, 100, 20, a))
        assertFalse(Blur.patchesChanged(pa, listOf(Blur.Patch(0, 0, 100, 20, b))))
        // 5% of the pixels changed a lot: mean diff ~ 7.5 > 3
        b.submat(0, 20, 0, 5).setTo(Scalar(200.0, 200.0, 200.0))
        assertTrue(Blur.patchesChanged(pa, listOf(Blur.Patch(0, 0, 100, 20, b))))
        assertTrue(Blur.patchesChanged(pa, listOf(Blur.Patch(1, 0, 100, 20, a))))
        assertTrue(Blur.patchesChanged(null, pa))
    }

    @Test
    fun processorEmitsOnceForAStaticScreenAndClears() {
        var enabled = true
        val emitted = CountDownLatch(1)
        var emits = 0
        var clears = 0
        val p = BlurOverlayProcessor(
            area = WWGame::blurArea, enabled = { enabled }, algorithm = { Blur.INPAINT_ALGORITHM }, interval = { 0.0 },
            emitPatches = { w, h, patches -> assertEquals(2376, w); assertEquals(1080, h); assertEquals(1, patches.size); emits++; emitted.countDown() },
            clearPatches = { clears++ },
        )
        val f = frame()
        p.nextFrame(f) // not visible yet: nothing
        p.setVisible(true)
        p.nextFrame(f)
        assertTrue(emitted.await(5, TimeUnit.SECONDS))
        repeat(3) { p.nextFrame(f); Thread.sleep(150) }
        Thread.sleep(300)
        assertEquals(1, emits, "unchanged patches are not sent again")
        enabled = false
        p.refresh()
        assertEquals(1, clears)
        p.close()
    }

    @Test
    fun applyHidesTheTextAndKeepsTheRest() {
        for (alg in listOf(Blur.INPAINT_ALGORITHM, Blur.BLUR_ALGORITHM)) {
            val original = frame()
            val f = original.clone()
            val rects = Blur.rects(WWGame::blurArea, f.cols(), f.rows())
            Blur.apply(f, rects, alg)
            val region = f.submat(rects[0])
            assertTrue(whiteFraction(region) < 0.002, "$alg leaves text: ${whiteFraction(region)}")
            // everything outside the box is unchanged
            val diff = Mat()
            Core.absdiff(original, f, diff)
            diff.submat(rects[0]).setTo(Scalar(0.0, 0.0, 0.0))
            val gray = Mat()
            Imgproc.cvtColor(diff, gray, Imgproc.COLOR_BGR2GRAY)
            assertEquals(0, Core.countNonZero(gray), "$alg changed pixels outside the blur area")
            listOf(region, diff, gray, f, original).forEach { it.release() }
        }
        // no area: untouched
        val f = frame()
        val before = f.clone()
        Blur.apply(f, emptyList(), Blur.INPAINT_ALGORITHM)
        val diff = Mat()
        Core.absdiff(before, f, diff)
        assertEquals(0.0, Core.sumElems(diff).`val`.sum())
    }
}
