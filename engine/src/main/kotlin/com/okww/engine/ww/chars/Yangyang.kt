package com.okww.engine.ww.chars

import com.okww.engine.ww.combat.BaseCombatTask

/** Port of src/char/Yangyang.py: Aero battery/sub-DPS rotation. */
class Yangyang(
    task: BaseCombatTask,
    index: Int,
    charName: String? = null,
    confidence: Double = 1.0,
    ringIndex: Int = -1,
    charType: CharType = CharType.MAIN_DPS,
    buffTime: Double? = null,
) : BaseChar(task, index, charName, confidence, ringIndex, charType, buffTime) {

    override fun doPerform() {
        if (hasIntro) continuesNormalAttack(0.6)
        waitDown()

        clickResonance(sendClick = true, timeOut = 1.0)
        if (isMouseForteFull()) heavyClickForte { isMouseForteFull() }
        clickEcho(timeOut = 0.0)
        if (clickLiberation(sendClick = true, waitIfCdReady = 0.0)) {
            continuesNormalAttack(0.5)
        } else {
            continuesNormalAttack(0.8, clickResonanceIfReadyAndReturn = true)
        }
        switchNextChar()
    }
}
