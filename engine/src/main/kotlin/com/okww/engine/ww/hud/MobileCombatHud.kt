package com.okww.engine.ww.hud

import com.okww.engine.core.Box
import com.okww.engine.core.ColorRange
import com.okww.engine.core.ColorUtil
import com.okww.engine.core.pyRound
import com.okww.engine.task.BaseTask
import kotlin.math.hypot

/**
 * Mobile HUD regions used by combat: skill buttons (bottom-right cluster), cooldown digits, enemy/boss HP bars,
 * the interaction prompt and realm detection. Reference space: 3168x1440 display pixels.
 */
object MobileCombatHud {
    data class Button(val name: String, val cx: Int, val cy: Int, val r: Int)

    val resonance = Button("resonance", 2354, 1262, 78)
    val echo = Button("echo", 2347, 1016, 78)
    val liberation = Button("liberation", 2189, 1142, 62)
    val tool = Button("tool", 2570, 895, 55)
    val attack = Button("attack", 2570, 1115, 110)
    val skillButtons = listOf(resonance, echo, liberation)

    val textWhite = ColorRange.rgb(244, 255, 244, 255, 244, 255)

    /** Inner square of a round button (where the glyph / cooldown digits are drawn), in frame px. */
    fun buttonBox(t: BaseTask, b: Button, inner: Double = 0.8): Box {
        val r = (b.r * inner).toInt()
        return MobileHud.refBox(t, b.cx - r, b.cy - r, 2 * r, 2 * r, b.name)
    }

    /** Fraction of pure-white glyph pixels in the button (an available skill has a bright white icon). */
    fun whiteRatio(t: BaseTask, b: Button): Double = t.executor.scene.cached("mhud.white.${b.name}") {
        val f = t.frame ?: return@cached 0.0
        ColorUtil.calculateColorPercentage(f, textWhite, buttonBox(t, b))
    }

    /** White share above which a skill icon counts as lit (cooldown digits alone: 0.03-0.066). */
    const val LIT_RATIO = 0.075

    /** Minimal white share of a dim button showing cooldown digits. */
    const val DIGITS_MIN_RATIO = 0.012

    /** Icon lit = clearly more white than cooldown digits alone (~0.03-0.06) produce. */
    fun lit(t: BaseTask, b: Button, threshold: Double = LIT_RATIO) = whiteRatio(t, b) > threshold

    /** Region holding the three skill buttons (where cooldown digits are drawn). */
    fun cdRegion(t: BaseTask): Box = MobileHud.refBox(t, 2100, 930, 340, 420, "cd_region")

    /** Skill ("resonance"/"echo"/"liberation") whose button is nearest to [text]'s centre, if inside one. */
    fun nearestSkill(t: BaseTask, text: Box): String? {
        val cx = text.x + text.width / 2.0
        val cy = text.y + text.height / 2.0
        var best: Button? = null
        var bestD = Double.MAX_VALUE
        for (b in skillButtons) {
            val c = buttonBox(t, b, 1.0)
            val d = hypot(c.x + c.width / 2.0 - cx, c.y + c.height / 2.0 - cy)
            if (d < bestD && d < c.width * 0.6) {
                bestD = d; best = b
            }
        }
        return best?.name
    }

    val cdRegex = Regex("\\d{1,2}\\.\\d")

    /** Cooldown seconds per skill read from the digits drawn on the buttons (0 = none visible). */
    fun readCooldowns(t: BaseTask): Map<String, Double> = t.executor.scene.cached("mhud.cds") {
        val res = HashMap<String, Double>()
        for (b in skillButtons) res[b.name] = 0.0
        // one OCR pass over the cluster (echo .. liberation)
        val region = cdRegion(t)
        val boxes = t.ocr(box = region, match = cdRegex, frameProcessor = { isolateWhite(it) })
        for (bx in boxes) {
            val v = bx.name?.let { cdRegex.find(it)?.value?.toDoubleOrNull() } ?: continue
            val cx = bx.x + bx.width / 2.0
            val cy = bx.y + bx.height / 2.0
            val nearest = skillButtons.minBy { b ->
                val c = buttonBox(t, b)
                hypot(c.x + c.width / 2.0 - cx, c.y + c.height / 2.0 - cy)
            }
            res[nearest.name] = v
        }
        res
    }

    /** Near-white text -> black on white (ok-ww isolate_white_text_to_black). */
    fun isolateWhite(img: org.opencv.core.Mat): org.opencv.core.Mat {
        val m = org.opencv.core.Mat()
        org.opencv.core.Core.inRange(img, org.opencv.core.Scalar(0.0, 0.0, 0.0), org.opencv.core.Scalar(240.0, 240.0, 240.0), m)
        val out = org.opencv.core.Mat()
        org.opencv.imgproc.Imgproc.cvtColor(m, out, org.opencv.imgproc.Imgproc.COLOR_GRAY2BGR)
        m.release()
        return out
    }

    // ------------------------------------------------------------------ enemies

    val enemyHealthRed = ColorRange.rgb(174, 225, 55, 85, 55, 76)
    val bossHealthColor = ColorRange.rgb(245, 255, 30, 185, 4, 75)

    /** Small red HP bars over enemies anywhere in the play area (same rendering as on PC). */
    fun enemyHealthBars(t: BaseTask, inCombat: Boolean): List<Box> = t.executor.scene.cached("mhud.hp.$inCombat") {
        val f = t.frame ?: return@cached emptyList()
        val h = t.height
        val w = t.width
        val minH = pyRound(h * 9.0 / 2160).coerceAtLeast(3)
        val minW = pyRound(w * (if (inCombat) 12.0 else 100.0) / 3840 * (16.0 / 9) / (w.toDouble() / h)).coerceAtLeast(6)
        // exclude the HUD clusters (portraits, buttons) to avoid red icons
        val area = Box(pyRound(w * 0.05), pyRound(h * 0.06), pyRound(w * 0.80), pyRound(h * 0.74))
        ColorUtil.findColorRectangles(f, enemyHealthRed, minW, minH, maxHeight = minH * 3, threshold = 0.95, box = area)
    }

    /** Boss HP bar at the top centre (PC region mapped into the UI safe area). */
    fun bossHealthBar(t: BaseTask): Box? = t.executor.scene.cached("mhud.boss") {
        val f = t.frame ?: return@cached null
        val region = t.boxOfScreen(1269.0 / 3840, 58.0 / 2160, 2533.0 / 3840, 200.0 / 2160, hcenter = true)
        val minH = pyRound(t.height * 9.0 / 2160 * 1.3).coerceAtLeast(3)
        val rects = ColorUtil.findColorRectangles(f, bossHealthColor, pyRound(t.width * 12.0 / 3840), minH, threshold = 0.95, box = region)
        if (rects.size == 1) rects[0] else null
    }

    fun hasHealthBar(t: BaseTask, inCombat: Boolean) = enemyHealthBars(t, inCombat).isNotEmpty() || bossHealthBar(t) != null

    // ------------------------------------------------------------------ interaction prompt ("F")

    /** Search region of the interaction list (right of centre). */
    fun interactRegion(t: BaseTask) = MobileHud.refBox(t, 1880, 300, 760, 560, "interact_region")

    /** The hexagon icon of the first/selected interaction entry. */
    fun findInteract(t: BaseTask, threshold: Double = 0.7): Box? = t.executor.scene.cached("mhud.interact.$threshold") {
        val region = interactRegion(t)
        // Auto Pick looks for it ten times a second; the match over this large region was the engine's main cost
        if (!MobileHud.mayContainGlyph(t, "mhud_interact", region, threshold)) return@cached null
        t.findOne("mhud_interact", box = region, threshold = threshold, frameProcessor = MobileHud.binarizeWhite)
    }

    /** Text of the entry next to an interaction icon. */
    fun interactTextBox(t: BaseTask, icon: Box): Box =
        Box(icon.x + icon.width, icon.y - icon.height / 4, pyRound(icon.width * 9.5), pyRound(icon.height * 1.5), name = "interact_text")

    // ------------------------------------------------------------------ realm

    fun inRealmIcon(t: BaseTask): Boolean = t.executor.scene.cached("mhud.realm") {
        MobileHud.findGlyph(t, "mhud_realm_exit", 0.7) != null
    }
}
