package com.okww.engine.ww.chars

import com.okww.engine.core.Box
import com.okww.engine.ww.Labels
import com.okww.engine.ww.combat.BaseCombatTask
import com.okww.engine.ww.task.isolateGuaStrokes
import com.okww.engine.ww.timeNow
import kotlin.math.abs

private const val GEN = "G" // 艮
private const val ZHEN = "Z" // 震

/** Port of src/char/Douling.py. */
class Douling(
    task: BaseCombatTask, index: Int, charName: String? = null, confidence: Double = 1.0, ringIndex: Int = -1,
    charType: CharType = CharType.MAIN_DPS, buffTime: Double? = null,
) : BaseChar(task, index, charName, confidence, ringIndex, charType, buffTime) {
    var _segment = 1

    override fun doPerform() {
        if (_segment == 1) _doSegment1() else _doSegment2()
    }

    fun _doSegment1() {
        _normalAttackCycle(1.2)
        if (flying()) waitDown()
        checkCombat()
        val clicked = clickResonance(sendClick = true, timeOut = 0.5).clicked
        if (!clicked) {
            _finishAndReset()
            return
        }
        sleep(0.2)
        if (flying()) waitDown()
        checkCombat()
        _normalAttackCycle(1.0)
        _segment = 2
        switchNextChar()
    }

    fun _doSegment2() {
        checkCombat()
        task.jump(afterSleep = 0.01)
        sleep(0.05)
        checkCombat()
        if (flying()) {
            click()
            sleep(0.05)
        } else waitDown()
        checkCombat()
        _heavyAttackHold(2.5)
        clickEcho(timeOut = 0.0)
        clickLiberation()
        _segment = 1
        switchNextChar()
    }

    fun _finishAndReset() {
        clickEcho(timeOut = 0.0)
        clickLiberation()
        _segment = 1
        switchNextChar()
    }

    fun _normalAttackCycle(duration: Double) {
        val start = timeNow()
        while (timeNow() - start < duration) {
            cycleStart()
            if (flying()) {
                waitDown()
                break
            }
            click()
            cycleSleep()
        }
    }

    /**
     * Reads the hexagram row (卦象) above the skill bar, left to right, e.g. "GZZZ" (G = 艮, Z = 震).
     * Returns "" when no hexagram can be read.
     */
    fun gua(): String {
        val box = task.boxOfScreenScaled(3840, 2160, 1664, 1776, 2138, 1869, name = "douling_gua", hcenter = true)
        val found = ArrayList<Pair<Box, String>>()
        for ((label, kind) in listOf(Labels.douling_gen to GEN, Labels.douling_zhen to ZHEN)) {
            for (b in task.findFeature(label, box = box, threshold = 0.65, frameProcessor = ::isolateGuaStrokes)) {
                found.add(b to kind)
            }
        }
        val kept = ArrayList<Pair<Box, String>>()
        for ((b, kind) in found.sortedByDescending { it.first.confidence }) {
            // both glyphs can match the same slot weakly, keep the better one
            if (kept.all { (k, _) -> abs(b.x - k.x) > b.width * 0.6 }) kept.add(b to kind)
        }
        return kept.sortedBy { it.first.x }.joinToString("") { it.second }
    }

    fun _heavyAttackHold(duration: Double) {
        val retries = 3
        repeat(retries) {
            checkCombat()
            // read again on every retry, an interrupted hold may already have consumed some hexagrams
            val gua = gua()
            if (gua.length == 1) {
                // one hexagram is not enough for an enhanced heavy, holding would cast 鬼门占卦 (self damage) instead
                return
            }
            task.mouseDown()
            val start = timeNow()
            var interrupted = false
            var spent = 0
            while (timeNow() - start < duration) {
                if (flying()) {
                    interrupted = true
                    break
                }
                if (gua.isNotEmpty()) {
                    // each enhanced heavy consumes two hexagrams, release once fewer than two are left
                    task.nextFrame()
                    spent = if (gua().length < 2) spent + 1 else 0
                    if (spent >= 2) break
                } else sleep(0.1)
            }
            task.mouseUp()
            sleep(0.01)
            if (!interrupted) return
            waitDown()
        }
    }

    override fun getSwitchPriority(currentChar: BaseChar?, hasIntro: Boolean, targetLowCon: Boolean): Int {
        if (timeElapsedAccountingForFreeze(lastPerform) < 8) return SwitchPriority.NO
        return SwitchPriority.NORMAL
    }
}
