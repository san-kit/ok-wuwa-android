package com.okww.engine.ww.chars

import com.okww.engine.ww.combat.BaseCombatTask

/** Port of src/char/Danjin.py. */
class Danjin(
    task: BaseCombatTask, index: Int, charName: String? = null, confidence: Double = 1.0, ringIndex: Int = -1,
    charType: CharType = CharType.MAIN_DPS, buffTime: Double? = null,
) : BaseChar(task, index, charName, confidence, ringIndex, charType, buffTime) {

    override fun doPerform() {
        val liberated = clickLiberation()
        if (liberated) {
            sleep(1.2)
            clickEcho(timeOut = 2.0)
            return switchNextChar()
        }
        if (isForteFull() && hasIntro) {
            val duration = 0.8
            if (task.debug) task.screenshot("danjin_heavy")
            heavyAttack(duration)
            sleep(0.2)
            normalAttack()
            sleep(0.1)
            return switchNextChar()
        }
        if (hasIntro) {
            continuesNormalAttack(1.1)
        } else {
            waitDown()
            continuesNormalAttack(0.4, interval = 0.1)
        }
        continuesClick(getResonanceKey(), 1.1, interval = 0.2)
        switchNextChar()
    }
}
