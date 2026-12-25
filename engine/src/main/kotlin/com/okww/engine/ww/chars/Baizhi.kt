package com.okww.engine.ww.chars

import com.okww.engine.ww.combat.BaseCombatTask

/** Port of src/char/Baizhi.py. */
class Baizhi(
    task: BaseCombatTask, index: Int, charName: String? = null, confidence: Double = 1.0, ringIndex: Int = -1,
    charType: CharType = CharType.MAIN_DPS, buffTime: Double? = null,
) : BaseChar(task, index, charName, confidence, ringIndex, charType, buffTime) {

    override fun doPerform() {
        if (hasIntro) {
            logger.debug("has_intro wait click 1.2 sec")
            continuesNormalAttack(1.2, clickResonanceIfReadyAndReturn = true)
        }
        clickLiberation(conLessThan = 1.0)
        clickResonance()
        clickEcho()
        switchNextChar()
    }
}
