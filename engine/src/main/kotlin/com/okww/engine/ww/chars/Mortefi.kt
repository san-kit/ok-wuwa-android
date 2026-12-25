package com.okww.engine.ww.chars

import com.okww.engine.ww.combat.BaseCombatTask

/** Port of src/char/Mortefi.py. */
class Mortefi(
    task: BaseCombatTask, index: Int, charName: String? = null, confidence: Double = 1.0, ringIndex: Int = -1,
    charType: CharType = CharType.MAIN_DPS, buffTime: Double? = null,
) : BaseChar(task, index, charName, confidence, ringIndex, charType, buffTime) {
    override fun doPerform() {
        waitDown()
        val liberated = clickLiberation()
        clickResonance()
        clickEcho()
        if (!liberated) clickLiberation(waitIfCdReady = 1.0)
        switchNextChar()
    }
}
