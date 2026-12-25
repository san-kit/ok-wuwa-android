package com.okww.engine.ww.chars

import com.okww.engine.ww.combat.BaseCombatTask
import com.okww.engine.ww.timeNow

/** Port of src/char/Qiuyuan.py. */
class Qiuyuan(
    task: BaseCombatTask,
    index: Int,
    charName: String? = null,
    confidence: Double = 1.0,
    ringIndex: Int = -1,
    charType: CharType = CharType.MAIN_DPS,
    buffTime: Double? = null,
) : BaseChar(task, index, charName, confidence, ringIndex, charType, buffTime) {

    override fun doPerform() {
        if (hasIntro) continuesNormalAttack(1.17)
        if (flying()) waitDown()
        var start = timeNow()
        var timeout: () -> Boolean = { timeNow() - start < 1.2 }
        if (hasSubDpsIntro) timeout = { timeNow() - start < 4 }
        while (timeout()) {
            clickEcho(timeOut = 0.0)
            if (timeNow() - start < 0.5 && clickLiberation()) start = timeNow()
            if (heavyClickForte { isMouseForteFull() } == true) {
                switchNextChar()
                return
            }
            if (flying() && !isMouseForteFull()) shorekeeperAutoDodge()
            click()
            checkCombat()
            task.nextFrame()
        }
        clickResonance()
        switchNextChar()
    }

    fun shorekeeperAutoDodge(): Boolean? = shorekeeperAutoDodgeFor()
}
