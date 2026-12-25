package com.okww.engine.ww.chars

import com.okww.engine.ww.combat.BaseCombatTask
import com.okww.engine.ww.timeNow

/** Port of src/char/Xiangliyao.py. */
class Xiangliyao(
    task: BaseCombatTask,
    index: Int,
    charName: String? = null,
    confidence: Double = 1.0,
    ringIndex: Int = -1,
    charType: CharType = CharType.MAIN_DPS,
    buffTime: Double? = null,
) : BaseChar(task, index, charName, confidence, ringIndex, charType, buffTime) {
    var liberationTime = 0.0

    override fun doPerform() {
        waitDown()
        if (clickLiberation()) liberationTime = timeNow()
        if (stillInLiberation()) {
            while (!clickResonance(sendClick = true).clicked) continuesNormalAttack(1.0)
        } else if (echoAvailable()) {
            logger.debug("click_echo")
            clickEcho()
        } else {
            clickResonance(sendClick = true)
        }
        switchNextChar()
    }

    fun stillInLiberation(): Boolean = timeElapsedAccountingForFreeze(liberationTime) < 25
}
