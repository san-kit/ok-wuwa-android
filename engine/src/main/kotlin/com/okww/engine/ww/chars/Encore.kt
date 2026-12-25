package com.okww.engine.ww.chars

import com.okww.engine.ww.combat.BaseCombatTask
import com.okww.engine.ww.timeNow

/** Port of src/char/Encore.py. */
class Encore(
    task: BaseCombatTask, index: Int, charName: String? = null, confidence: Double = 1.0, ringIndex: Int = -1,
    charType: CharType = CharType.MAIN_DPS, buffTime: Double? = null,
) : BaseChar(task, index, charName, confidence, ringIndex, charType, buffTime) {
    var lastHeavy = 0.0
    var liberationTime = 0.0
    var lastResonance = 0.0

    fun stillInLiberation(): Boolean = timeElapsedAccountingForFreeze(liberationTime) < 9.5

    override fun switchOut(conFull: Boolean) {
        super.switchOut(conFull = conFull)
        lastResonance = 0.0
    }

    override fun getSwitchPriority(currentChar: BaseChar?, hasIntro: Boolean, targetLowCon: Boolean): Int {
        logger.debug("encore last heavy time $lastHeavy ${timeElapsedAccountingForFreeze(lastHeavy, true)}")
        if (timeElapsedAccountingForFreeze(lastHeavy, true) < 4.6) return SwitchPriority.NO
        if (stillInLiberation() || canResonanceStep2()) {
            logger.info("switch priority MAX because still in liberation")
            return SwitchPriority.MUST
        }
        return super.getSwitchPriority(currentChar, hasIntro, targetLowCon)
    }

    override fun doPerform() {
        if (hasIntro) {
            val elapsed = timeElapsedAccountingForFreeze(liberationTime)
            logger.debug("encore wait intro $elapsed")
            if (6 < elapsed && elapsed < 10 && isMouseForteFull()) {
                logger.debug("encore heavy attack after intro")
                heavyAttack(1.2)
                sleep(0.1)
                lastHeavy = timeNow()
                return switchNextChar()
            } else waitDown()
        }
        if (stillInLiberation()) {
            n4()
            return switchNextChar()
        }
        if (clickResonance().clicked) {
            if (!canResonanceStep2(delay = 4.0)) {
                lastResonance = timeNow()
                return switchNextChar()
            }
        }
        if (!needFastPerform() && !isOpenWorldAutoCombat() && clickLiberation(waitIfCdReady = 0.4)) {
            liberationTime = timeNow()
            n4()
            return switchNextChar()
        } else logger.info("Encore nothing is available")
        if (echoAvailable()) {
            logger.debug("click_echo")
            clickEcho()
            return switchNextChar()
        }
        switchNextChar()
    }

    fun canResonanceStep2(delay: Double = 2.0): Boolean = timeElapsedAccountingForFreeze(lastResonance, true) < delay

    @Suppress("UNUSED_PARAMETER")
    fun n4(duration0: Double = 2.0) {
        val duration = if (clickResonance().clicked) 2.7 else 2.4
        if (timeElapsedAccountingForFreeze(liberationTime) < 6) {
            logger.debug("encore liberation n4")
            continuesNormalAttack(duration = duration)
        } else if (isMouseForteFull()) {
            heavyAttack()
            logger.debug("encore liberation heavy")
            lastHeavy = timeNow()
        } else {
            logger.debug("encore liberation nothing to do")
            clickResonance()
        }
    }
}
