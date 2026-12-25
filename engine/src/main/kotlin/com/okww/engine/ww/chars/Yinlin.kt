package com.okww.engine.ww.chars

import com.okww.engine.ww.combat.BaseCombatTask

/** Port of src/char/Yinlin.py. */
class Yinlin(
    task: BaseCombatTask,
    index: Int,
    charName: String? = null,
    confidence: Double = 1.0,
    ringIndex: Int = -1,
    charType: CharType = CharType.MAIN_DPS,
    buffTime: Double? = null,
) : BaseChar(task, index, charName, confidence, ringIndex, charType, buffTime) {

    override fun doPerform() {
        if (hasIntro) sleep(0.4)
        val liberation = clickLiberation()
        if (isMouseForteFull()) {
            if (!hasIntro && !liberation) normalAttack()
            heavyAttack()
            sleep(0.4)
        } else if (clickResonance(sendClick = false).clicked) {
            sleep(0.1)
        } else if (echoAvailable()) {
            clickEcho()
        } else {
            heavyAttack()
        }
        switchNextChar()
    }
}
