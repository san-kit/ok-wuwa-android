package com.okww.engine.ww.hud

import com.okww.engine.core.Box
import com.okww.engine.core.pyRound
import com.okww.engine.task.BaseTask
import com.okww.engine.ww.Labels
import com.okww.engine.ww.WWGame
import org.opencv.core.Mat

/**
 * Detection of the Wuthering Waves MOBILE in-world HUD (default layout). Regions are defined in the 3168x1440
 * display reference space of the phone and mapped onto the current frame (edge anchored like the HUD itself).
 *
 * Everything is memoised per frame through the executor scene.
 */
object MobileHud {
    const val REF_W = 3168.0
    const val REF_H = 1440.0

    val binarizeWhite: (Mat) -> Mat = { WWGame.binarizeForMatching(it, WWGame.MHUD_WHITE) }

    /** Off-field portrait search boxes (top, bottom) in reference px. */
    val portraitRef = listOf(Box(2740, 280, 200, 170), Box(2740, 460, 200, 170))

    /** Maps a reference-space box onto the frame, anchoring to the nearer horizontal edge. */
    fun refBox(t: BaseTask, b: Box, name: String? = null): Box {
        val w = t.width.toDouble()
        val h = t.height.toDouble()
        val scale = minOf(w / REF_W, h / REF_H)
        fun ax(v: Double) = if (v > REF_W / 2) w - (REF_W - v) * scale else v * scale
        val x1 = ax(b.x.toDouble())
        val x2 = ax((b.x + b.width).toDouble())
        val y1 = b.y * h / REF_H
        val y2 = (b.y + b.height) * h / REF_H
        return Box(pyRound(x1), pyRound(y1), maxOf(1, pyRound(x2 - x1)), maxOf(1, pyRound(y2 - y1)), name = name ?: b.name)
    }

    fun refBox(t: BaseTask, x: Int, y: Int, w: Int, h: Int, name: String? = null) = refBox(t, Box(x, y, w, h), name)

    /**
     * False when [region] cannot hold a match of the binarized glyph [name] at [threshold]. For binary images a window
     * with k white pixels reaches at most sqrt(k(1-t) / (a(1-w))) against a template with a white pixels (t, w: the
     * white fractions), so a match needs k >= threshold^2 * a. When no template-sized window of the search area (the
     * region clamped to the frame, as FeatureSet searches it) has that many, there is nothing to find: exact, and much
     * cheaper than matching a large region (the open world rarely has white there).
     */
    fun mayContainGlyph(t: BaseTask, name: String, region: Box, threshold: Double): Boolean {
        val f = t.frame ?: return true
        val tmpl = t.getFeatureByName(name)?.mat ?: return true
        if (tmpl.channels() != 1) return true
        val need = threshold * threshold * org.opencv.core.Core.countNonZero(tmpl) * 0.95
        val x1 = maxOf(region.x, 0); val y1 = maxOf(region.y, 0)
        val x2 = minOf(region.x + region.width, f.cols()); val y2 = minOf(region.y + region.height, f.rows())
        if (x2 - x1 < tmpl.cols() || y2 - y1 < tmpl.rows()) return true
        val crop = f.submat(org.opencv.core.Rect(x1, y1, x2 - x1, y2 - y1))
        val bin = binarizeWhite(crop)
        val sums = Mat()
        try {
            if (org.opencv.core.Core.countNonZero(bin) < need) return false
            // white pixels of every template-sized window (a sliding sum; windows over the edge only count less)
            org.opencv.imgproc.Imgproc.boxFilter(
                bin, sums, org.opencv.core.CvType.CV_32F, org.opencv.core.Size(tmpl.cols().toDouble(), tmpl.rows().toDouble()),
                org.opencv.core.Point(-1.0, -1.0), false, org.opencv.core.Core.BORDER_CONSTANT,
            )
            return org.opencv.core.Core.minMaxLoc(sums).maxVal / 255.0 >= need
        } finally {
            sums.release(); bin.release(); crop.release()
        }
    }

    /** A static HUD glyph (white on translucent disc), matched binarized near its usual place. */
    fun findGlyph(t: BaseTask, name: String, threshold: Double = 0.7): Box? =
        t.findOne(name, horizontalVariance = 0.01, verticalVariance = 0.02, threshold = threshold, frameProcessor = binarizeWhite)

    /**
     * The world HUD is on screen (not in a menu, dialog, cut-scene or ultimate animation). The revival item popup (a
     * downed member's portrait tapped, or a member died) only dims the HUD on the phone, where on PC it hides it: the
     * glyphs still match behind it, so it is checked here. Without it the "character dead" checks (popup shown and HUD
     * gone) never fired: a task tapped the downed member's portrait again and again and fought on behind the popup.
     */
    fun hudVisible(t: BaseTask): Boolean = t.executor.scene.cached("mhud.visible") {
        (findGlyph(t, "mhud_dodge") != null || findGlyph(t, "mhud_jump") != null) && !revivePopup(t)
    }

    /** The "Select a Revival Item" popup is open. */
    fun revivePopup(t: BaseTask): Boolean = t.findOne(Labels.revive_confirm_hcenter_vcenter, threshold = 0.8) != null

    fun portraitBox(t: BaseTask, slot: Int): Box = refBox(t, portraitRef[slot], "portrait_$slot")

    /** Where the liberation-ready / concerto marks of portrait [slot] are (top-right of the portrait). */
    val libMarkRef = listOf(Box(2860, 315, 76, 76), Box(2860, 499, 76, 76))

    fun libMarkBox(t: BaseTask, slot: Int): Box = refBox(t, libMarkRef[slot], "lib_mark_$slot")
}
