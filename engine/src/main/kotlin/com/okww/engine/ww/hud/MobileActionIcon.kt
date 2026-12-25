package com.okww.engine.ww.hud

import com.okww.engine.core.Box
import com.okww.engine.core.Log
import com.okww.engine.task.BaseTask
import com.okww.engine.ww.WWGame
import org.opencv.core.Core
import org.opencv.core.Mat
import org.opencv.core.Rect
import org.opencv.imgproc.Imgproc

/**
 * Character "action" states on the mobile HUD.
 *
 * On PC some characters get extra action icons right of the lock-on skull (the skull then moves to the "long" /
 * "long2" slots, which ok-ww checks with `has_long_action()`). The phone shows such an action by changing the icon
 * of the attack button instead (each character's idle icon is its weapon glyph, e.g. a fist, crystals, a sword).
 *
 * The idle glyph of every character is learned while it is on the field out of combat; afterwards the attack
 * button "changed" when the current glyph no longer matches it.
 */
object MobileActionIcon {
    private const val TAG = "MobileActionIcon"

    /** Attack button glyph area (reference px). */
    private val regionRef = Box(2570 - 92, 1112 - 92, 184, 184)

    /** Learned idle glyphs: character template name -> binarized inner crop (shared by the executors). */
    private val idle = java.util.concurrent.ConcurrentHashMap<String, Mat>()

    /** Where learned glyphs are kept across engine restarts (`<data>/action_icons`, set by the task executor). */
    @Volatile
    private var dir: java.io.File? = null

    private fun attach(t: BaseTask) {
        if (dir != null) return
        attachDir(t.executor.configFolder?.parentFile?.let { java.io.File(it, "action_icons") } ?: return)
    }

    /** Sets the folder of the learned icons (loads the ones saved earlier). */
    fun attachDir(d: java.io.File) {
        if (dir != null) return
        synchronized(this) {
            if (dir != null) return
            dir = d
            d.listFiles { f -> f.name.endsWith(".png") }?.forEach { f ->
                val m = org.opencv.imgcodecs.Imgcodecs.imread(f.absolutePath, org.opencv.imgcodecs.Imgcodecs.IMREAD_GRAYSCALE)
                if (!m.empty()) idle.putIfAbsent(f.name.removeSuffix(".png"), m)
            }
            if (idle.isNotEmpty()) Log.i(TAG, "loaded idle attack icons ${idle.keys}")
        }
    }

    private fun save(name: String, m: Mat) {
        val d = dir ?: return
        try {
            d.mkdirs()
            org.opencv.imgcodecs.Imgcodecs.imwrite(java.io.File(d, "$name.png").absolutePath, m)
        } catch (e: Exception) {
            Log.w(TAG, "could not save the icon of $name: $e")
        }
    }

    /** Score under which the glyph counts as changed. */
    const val SAME_THRESHOLD = 0.55

    fun region(t: BaseTask): Box = MobileHud.refBox(t, regionRef, "attack_icon")

    /** Binarized attack button area of the current frame (memoised per frame). */
    private fun glyph(t: BaseTask): Mat? = t.executor.scene.cached("mhud.action.glyph") {
        val f = t.frame ?: return@cached null
        val b = region(t)
        if (b.x < 0 || b.y < 0 || b.x + b.width > f.cols() || b.y + b.height > f.rows()) return@cached null
        val crop = f.submat(Rect(b.x, b.y, b.width, b.height))
        val bin = WWGame.binarizeForMatching(crop, WWGame.MHUD_WHITE).let { m ->
            if (m.channels() == 1) m else Mat().also { g -> Imgproc.cvtColor(m, g, Imgproc.COLOR_BGR2GRAY); m.release() }
        }
        if (bin !== crop) crop.release()
        bin
    }

    fun hasIdle(name: String?) = name != null && idle.containsKey(name)

    fun hasIdle(t: BaseTask, name: String?): Boolean {
        attach(t); return hasIdle(name)
    }

    /** Inner part of the glyph (the template that is searched in the whole area), null if not a plausible icon. */
    private fun innerGlyph(t: BaseTask): Mat? {
        val g = glyph(t) ?: return null
        val inset = g.cols() / 7
        val inner = g.submat(Rect(inset, inset, g.cols() - 2 * inset, g.rows() - 2 * inset))
        val white = Core.countNonZero(inner).toDouble() / (inner.rows() * inner.cols())
        val out = if (white < 0.04 || white > 0.6) null else inner.clone()
        inner.release()
        return out
    }

    /** Stores the current attack glyph as [name]'s idle icon (only when it shows a reasonable glyph). */
    fun learn(t: BaseTask, name: String): Boolean {
        attach(t)
        val inner = innerGlyph(t) ?: return false
        idle[name] = inner
        save(name, inner)
        Log.i(TAG, "learned idle attack icon of $name")
        return true
    }

    private var candName: String? = null
    private var candMat: Mat? = null
    private var candTime = 0L

    /**
     * Learns the idle icon of [name] (the member on the field) once its attack glyph stayed the same for a second
     * while [quiet] (out of combat, no lock-on).
     */
    fun observe(t: BaseTask, name: String?, quiet: () -> Boolean) {
        attach(t)
        if (name == null || idle.containsKey(name)) return
        if (!MobileHud.hudVisible(t) || !quiet()) {
            candName = null; return
        }
        val inner = innerGlyph(t) ?: return
        val now = System.currentTimeMillis()
        val cand = candMat
        if (candName != name || cand == null) {
            candMat?.release(); candMat = inner; candName = name; candTime = now
            return
        }
        if (now - candTime < 1000) {
            inner.release(); return
        }
        val res = Mat()
        Imgproc.matchTemplate(inner, cand, res, Imgproc.TM_CCOEFF_NORMED)
        val sim = Core.minMaxLoc(res).maxVal
        res.release()
        if (sim >= 0.85) {
            idle[name] = inner
            save(name, inner)
            Log.i(TAG, "learned idle attack icon of $name (stable ${"%.2f".format(sim)})")
            candName = null
        } else {
            candMat?.release(); candMat = inner; candTime = now
        }
    }

    fun forget(name: String) {
        idle.remove(name)
        dir?.let { java.io.File(it, "$name.png").delete() }
    }

    /** Similarity of the attack glyph to [name]'s idle icon (null when not learned or not visible). */
    fun similarity(t: BaseTask, name: String?): Double? {
        attach(t)
        val ref = idle[name ?: return null] ?: return null
        return t.executor.scene.cached("mhud.action.sim.$name") {
            val g = glyph(t) ?: return@cached null
            if (g.cols() < ref.cols() || g.rows() < ref.rows()) return@cached null
            val res = Mat()
            Imgproc.matchTemplate(g, ref, res, Imgproc.TM_CCOEFF_NORMED)
            val v = Core.minMaxLoc(res).maxVal
            res.release()
            if (v.isNaN()) 0.0 else v
        }
    }

    /**
     * The learned character whose idle icon the attack button shows now (best >= [min]), among [names] — only when
     * it beats every other learned icon by [margin]: the idle icon mostly shows the weapon type, so characters with
     * the same weapon look alike and must not be told apart by it.
     */
    fun bestIdle(t: BaseTask, names: Collection<String>, min: Double = 0.8, margin: Double = 0.06): String? {
        attach(t)
        var best: String? = null
        var bestV = -1.0
        var second = -1.0
        for (n in idle.keys) {
            val v = similarity(t, n) ?: continue
            if (v > bestV) {
                second = bestV; bestV = v; best = n
            } else if (v > second) second = v
        }
        if (best == null || best !in names || bestV < min || bestV - second < margin) return null
        return best
    }

    /** Names with a learned idle icon. */
    fun learnedNames(): Set<String> = idle.keys.toSet()

    /** True: the attack button shows another icon than [name]'s idle one; false: idle; null: unknown. */
    fun changed(t: BaseTask, name: String?): Boolean? {
        if (!MobileHud.hudVisible(t)) return null
        val s = similarity(t, name) ?: return null
        val c = s < SAME_THRESHOLD
        if (name != lastName || c != lastChanged) {
            Log.d(TAG, "attack icon of $name changed=$c (${"%.2f".format(s)})")
            if (c && debugShots < 12 && t.executor.screenshotsFolder != null) {
                debugShots++
                t.screenshot("action_${name}_$debugShots")
            }
            lastName = name; lastChanged = c
        }
        return c
    }

    private var debugShots = 0
    private var lastName: String? = null
    private var lastChanged: Boolean? = null

    fun reset() {
        idle.clear()
        dir?.listFiles()?.forEach { it.delete() }
    }
}
