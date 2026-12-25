package com.okww.engine.ww.chars

import com.okww.engine.ww.Labels
import com.okww.engine.ww.combat.BaseCombatTask
import com.okww.engine.ww.timeNow

/** Port of src/char/Suisui.py. */
class Suisui(
    task: BaseCombatTask,
    index: Int,
    charName: String? = null,
    confidence: Double = 1.0,
    ringIndex: Int = -1,
    charType: CharType = CharType.MAIN_DPS,
    buffTime: Double? = null,
) : BaseChar(task, index, charName, confidence, ringIndex, charType, buffTime) {
    companion object {
        const val ATTACK_INTERVAL = 0.1
        const val FORTE_TIMEOUT = 26.0
        const val CONCERTO_TIMEOUT = 12.0
        const val FORTE3_SWITCH_LOCKOUT = 16.0
        const val MAIN_DPS_FORTE3_SWITCH_LOCKOUT = 32
    }

    var lastForte3Switch = -1.0
    var shouldHeavy = false

    override fun resetState() {
        super.resetState()
        lastForte3Switch = -1.0
        shouldHeavy = false
    }

    override fun doPerform() {
        if (!shouldHeavy) shouldHeavy = hasIntro
        performForte3Rotation()
        switchNextChar()
    }

    fun performForte3Rotation() {
        var start = timeNow()
        if (shouldHeavy) {
            if (hasIntro) heavyAttack(1.5)
            clickResonance()
            shouldHeavy = false
        }
        var broke = false // Python while/else
        while (timeElapsedAccountingForFreeze(start) < FORTE_TIMEOUT) {
            if (forte3Available()) {
                logger.debug("forte3 available")
                broke = true
                break
            } else if (forte2Available() || forte3Available()) {
                logger.debug("forte2 available")
                for (i in 0 until 7) {
                    if (forte3Available()) break
                    click(afterSleep = 0.1)
                }
                broke = true
                break
            }
            cycleStart()
            if (!hasIntro) {
                if (tryE()) {
                    // do_perform switches once after this returns; switching here too
                    // sent a second switch from a character no longer on field.
                    return
                }
            }
            click()
            cycleSleep(ATTACK_INTERVAL)
        }
        if (!broke) {
            logger.warning("Suisui forte3 detection timed out")
            return
        }

        var liberationClicked = false
        start = timeNow()
        while (timeElapsedAccountingForFreeze(start) < CONCERTO_TIMEOUT) {
            if (!liberationClicked) {
                liberationClicked = clickLiberation(waitIfCdReady = 0.0)
                if (liberationClicked) {
                    task.nextFrame()
                    continue
                }
            }
            if (isConFull() && forte3Available()) return
            click(afterSleep = 0.1)
        }
        logger.warning("Suisui concerto fill timed out")
    }

    /** Python returns True or None. */
    fun tryE(): Boolean {
        if (task.findOne(Labels.suisui_e1) != null) {
            val start = timeNow()
            while (task.findOne(Labels.suisui_e1) != null && timeElapsedAccountingForFreeze(start) < 2) {
                sendResonanceKey()
                sleep(0.05)
            }
            return true
        }
        return false
    }

    fun forte3Available(): Boolean = task.findOne(Labels.suisui_forte3, threshold = 0.75) != null

    fun forte2Available(): Boolean = task.findOne(Labels.suisui_forte2, threshold = 0.75) != null

    override fun switchOut(conFull: Boolean) {
        super.switchOut(conFull = conFull)
        if (conFull) lastForte3Switch = timeNow()
    }

    override fun getSwitchPriority(currentChar: BaseChar?, hasIntro: Boolean, targetLowCon: Boolean): Int {
        val sinceLast = timeElapsedAccountingForFreeze(lastForte3Switch)
        if (sinceLast > 40) return SwitchPriority.MUST
        else if (sinceLast < FORTE3_SWITCH_LOCKOUT) return SwitchPriority.NO
        val hasMainDps = task.chars.any { char -> char != null && char != this && char.isMainDps }
        if (hasMainDps) {
            if (currentChar != null && currentChar.isMainDps && hasIntro) return SwitchPriority.MUST
        }
        return super.getSwitchPriority(currentChar, hasIntro, targetLowCon)
    }
}
