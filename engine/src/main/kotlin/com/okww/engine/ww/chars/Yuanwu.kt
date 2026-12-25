package com.okww.engine.ww.chars

import com.okww.engine.ww.combat.BaseCombatTask

/** Port of src/char/Yuanwu.py. */
class Yuanwu(
    task: BaseCombatTask,
    index: Int,
    charName: String? = null,
    confidence: Double = 1.0,
    ringIndex: Int = -1,
    charType: CharType = CharType.MAIN_DPS,
    buffTime: Double? = null,
) : BaseChar(task, index, charName, confidence, ringIndex, charType, buffTime) {

    override fun doPerform() {
        if (clickLiberation(conLessThan = 1.0)) {
            clickResonance()
            switchNextChar()
            return
        }
        if (hasIntro) {
            continuesNormalAttack(1.2)
            switchNextChar()
            return
        }
        clickResonance()
        clickEcho()
        switchNextChar()
    }
}
