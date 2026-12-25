package com.okww.engine.ww.chars

import com.okww.engine.ww.combat.BaseCombatTask

/** Port of src/char/Calcharo.py. */
class Calcharo(
    task: BaseCombatTask, index: Int, charName: String? = null, confidence: Double = 1.0, ringIndex: Int = -1,
    charType: CharType = CharType.MAIN_DPS, buffTime: Double? = null,
) : BaseChar(task, index, charName, confidence, ringIndex, charType, buffTime) {
    override fun doPerform() {
        if (hasIntro) {
            logger.debug("Calcharo wait intro animation")
            sleep(1.0)
            task.waitInTeamAndWorld(timeOut = 3.0, raiseIfNotFound = false)
            checkCombat()
        }
        super.doPerform()
    }
}
