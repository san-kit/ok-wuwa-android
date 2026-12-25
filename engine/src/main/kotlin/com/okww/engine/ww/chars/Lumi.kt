package com.okww.engine.ww.chars

import com.okww.engine.ww.combat.BaseCombatTask
import com.okww.engine.ww.timeNow

/** Port of src/char/Lumi.py: quick Electro support rotation alternating skill modes when possible. */
class Lumi(
    task: BaseCombatTask, index: Int, charName: String? = null, confidence: Double = 1.0, ringIndex: Int = -1,
    charType: CharType = CharType.MAIN_DPS, buffTime: Double? = null,
) : BaseChar(task, index, charName, confidence, ringIndex, charType, buffTime) {
    companion object {
        const val FIELD_TIME_OUT = 5.0
    }

    override fun doPerform() {
        if (hasIntro) continuesNormalAttack(0.5)
        waitDown()

        val start = timeNow()
        clickEcho(timeOut = 0.0)
        clickLiberation(sendClick = true, waitIfCdReady = 0.0)

        while (timeElapsedAccountingForFreeze(start) < FIELD_TIME_OUT) {
            if (isConFull() && timeElapsedAccountingForFreeze(start) > 1.5) break
            if (resonanceAvailable()) {
                if (clickResonance(sendClick = true, timeOut = 1.0).clicked) {
                    continuesNormalAttack(0.4)
                    continue
                }
            }
            if (isMouseForteFull()) {
                heavyClickForte { isMouseForteFull() }
                continue
            }
            if (liberationAvailable()) {
                clickLiberation(sendClick = true, waitIfCdReady = 0.0)
                continue
            }
            click(interval = 0.1)
            sleep(0.05)
        }
        switchNextChar()
    }
}
