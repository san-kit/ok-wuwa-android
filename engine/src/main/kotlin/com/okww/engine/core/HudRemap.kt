package com.okww.engine.core

import kotlin.math.min

/**
 * Re-lays out one region of the PC (16:9) in-world HUD onto the phone HUD.
 *
 * A PC point p (3840x2160 reference px) maps to the phone HUD reference space (3168x1440 display px, the layout the
 * mobile client uses on this screen) as `dst + (p - src) * k`; the phone point is then mapped to frame pixels with
 * edge anchoring (or centre anchoring when [hcenter]).
 *
 * The phone draws the same icon art as PC, so PC templates found in these regions keep matching once moved and
 * scaled (measured TM_CCOEFF_NORMED 0.92-0.97 on the skill icons).
 */
data class HudRemapRule(
    val name: String,
    /** Source region (PC 3840x2160 px). A PC element whose centre lies inside belongs to the rule. */
    val srcX1: Double, val srcY1: Double, val srcX2: Double, val srcY2: Double,
    /** A PC anchor point and where it is on the phone (phone HUD reference px). */
    val srcAx: Double, val srcAy: Double, val dstAx: Double, val dstAy: Double,
    /** Phone reference px per PC reference px. */
    val k: Double,
    val hcenter: Boolean = false,
    /** When non-empty only these template/box names use the rule (the region is shared with other elements). */
    val names: Set<String> = emptySet(),
) {
    fun contains(cx: Double, cy: Double) = cx in srcX1..srcX2 && cy in srcY1..srcY2
}

class HudRemap(
    val rules: List<HudRemapRule>,
    /** Templates in a remapped region that are not HUD (menus/buttons drawn at the same place). */
    val exclude: Set<String> = emptySet(),
    val refW: Int = 3168,
    val refH: Int = 1440,
) {
    /** Rule for a named PC element with centre ([cx],[cy]) in 3840x2160 px; name-specific rules win. */
    fun ruleFor(name: String?, cx: Double, cy: Double): HudRemapRule? {
        if (name != null) {
            if (name in exclude) return null
            rules.firstOrNull { it.names.isNotEmpty() && name in it.names }?.let { return it }
        }
        return rules.firstOrNull { it.names.isEmpty() && it.contains(cx, cy) }
    }

    /** Phone reference -> frame scale. */
    fun frameScale(frameW: Int, frameH: Int): Double = min(frameW.toDouble() / refW, frameH.toDouble() / refH)

    /** Maps a PC 3840x2160 point to frame px. */
    fun map(rule: HudRemapRule, px: Double, py: Double, frameW: Int, frameH: Int): Pair<Double, Double> {
        val qx = rule.dstAx + (px - rule.srcAx) * rule.k
        val qy = rule.dstAy + (py - rule.srcAy) * rule.k
        val s = frameScale(frameW, frameH)
        val x = when {
            rule.hcenter -> frameW / 2.0 + (qx - refW / 2.0) * s
            qx > refW / 2.0 -> frameW - (refW - qx) * s
            else -> qx * s
        }
        val y = if (qy > refH / 2.0) frameH - (refH - qy) * s else qy * s
        return x to y
    }

    /** Frame px per PC 3840x2160 px inside [rule]. */
    fun scale(rule: HudRemapRule, frameW: Int, frameH: Int): Double = rule.k * frameScale(frameW, frameH)

    /**
     * Maps a PC box (3840x2160 px) to a frame box; null when no rule applies. Anonymous regions ([name] null, e.g.
     * `box_of_screen_scaled` boxes) must lie inside the rule's source region, so large regions are never remapped.
     */
    fun mapBox(name: String?, x: Double, y: Double, w: Double, h: Double, frameW: Int, frameH: Int): Box? {
        val rule = ruleFor(name, x + w / 2, y + h / 2) ?: return null
        if (name == null && rule.names.isEmpty()) {
            val tol = 24.0
            if (x < rule.srcX1 - tol || y < rule.srcY1 - tol || x + w > rule.srcX2 + tol || y + h > rule.srcY2 + tol) return null
        }
        val (fx, fy) = map(rule, x, y, frameW, frameH)
        val s = scale(rule, frameW, frameH)
        return Box(pyRound(fx), pyRound(fy), maxOf(1, pyRound(w * s)), maxOf(1, pyRound(h * s)), name = name)
    }
}
