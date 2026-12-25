package com.okww.engine.ww.chars

import com.okww.engine.ww.timeNow
import com.okww.engine.ww.combat.BaseCombatTask

/**
 * Port of src/char/Aalto.py. Fast Aero support rotation.
 *
 * Aalto mainly wants quick Concerto generation: cast Mist Avatar early, use Liberation/Echo when available, then
 * leave the field with his Outro ready.
 */
class Aalto(
    task: BaseCombatTask, index: Int, charName: String? = null, confidence: Double = 1.0, ringIndex: Int = -1,
    charType: CharType = CharType.MAIN_DPS, buffTime: Double? = null,
) : BaseChar(task, index, charName, confidence, ringIndex, charType, buffTime) {
    companion object {
        const val FIELD_TIME_OUT = 4.5
    }

    override fun doPerform() {
        if (hasIntro) continuesNormalAttack(0.4)
        waitDown()

        val start = timeNow()
        var skillUsed = clickResonance(sendClick = true, timeOut = 1.0).clicked
        clickEcho(timeOut = 0.0)
        var liberated = clickLiberation(sendClick = true, waitIfCdReady = 0.0)

        while (timeElapsedAccountingForFreeze(start) < FIELD_TIME_OUT) {
            if (isConFull()) break
            if (!skillUsed && resonanceAvailable()) {
                skillUsed = clickResonance(sendClick = true, timeOut = 1.0).clicked
                continue
            }
            if (!liberated && liberationAvailable()) {
                liberated = clickLiberation(sendClick = true, waitIfCdReady = 0.0)
                continue
            }
            click(interval = 0.1)
            sleep(0.05)
        }

        switchNextChar()
    }
}
