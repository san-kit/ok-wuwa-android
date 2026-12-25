package com.okww.engine.ww.chars

import com.okww.engine.ww.combat.BaseCombatTask
import com.okww.engine.ww.timeNow

/** Port of src/char/Jiyan.py. */
class Jiyan(
    task: BaseCombatTask, index: Int, charName: String? = null, confidence: Double = 1.0, ringIndex: Int = -1,
    charType: CharType = CharType.MAIN_DPS, buffTime: Double? = null,
) : BaseChar(task, index, charName, confidence, ringIndex, charType, buffTime) {
    override fun doPerform() {
        if (hasIntro) {
            logger.debug("jiyan wait intro")
            continuesNormalAttack(duration = 2.0)
            // fly check not work for jiyan
        }
        if (clickLiberation()) {
            val start = timeNow()
            while (timeNow() - start < 12) {
                if (clickResonance().clicked) {
                    // middle click = lock-on; on the phone it taps the lock-on (skull) button
                    task.middleClickRelative(0.5, 0.5)
                }
                normalAttack()
            }
            return switchNextChar()
        }
        var i = 0
        while (!isForteFull() && !isConFull()) {
            if (i % 4 == 0) {
                heavyAttack()
                if (resonanceAvailable() || echoAvailable()) {
                    // middle click = lock-on; on the phone it taps the lock-on (skull) button
                    task.middleClickRelative(0.5, 0.5)
                    break
                }
                i = 0
            }
            normalAttack()
            i += 1
        }
        if (!isForteFull() && resonanceAvailable()) clickResonance(postSleep = 1.0)
        if (echoAvailable()) clickEcho()
        switchNextChar()
    }
}
