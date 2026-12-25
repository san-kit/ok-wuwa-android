package com.okww.engine.ww.chars

import com.okww.engine.ww.combat.BaseCombatTask

/** Port of src/char/Taoqi.py. */
class Taoqi(
    task: BaseCombatTask,
    index: Int,
    charName: String? = null,
    confidence: Double = 1.0,
    ringIndex: Int = -1,
    charType: CharType = CharType.MAIN_DPS,
    buffTime: Double? = null,
) : BaseChar(task, index, charName, confidence, ringIndex, charType, buffTime) {

    override fun doPerform() {
        if (hasIntro) {
            waitDown()
            continuesNormalAttack(2.5)
        } else {
            clickLiberation()
            clickResonance()
            clickEcho(sleepTime = 0.1)
        }
        switchNextChar()
    }
}
