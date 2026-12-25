package com.okww.engine.ww.chars

import com.okww.engine.ww.Labels
import com.okww.engine.ww.timeNow
import com.okww.engine.ww.combat.BaseCombatTask

/** Port of src/char/Denia.py. */
class Denia(
    task: BaseCombatTask, index: Int, charName: String? = null, confidence: Double = 1.0, ringIndex: Int = -1,
    charType: CharType = CharType.MAIN_DPS, buffTime: Double? = null,
) : BaseChar(task, index, charName, confidence, ringIndex, charType, buffTime) {

    var lib2 = -1.0
    var lib1Casted = false

    override fun resetState() {
        super.resetState()
        lib2 = -1.0
        lib1Casted = false
    }

    override fun doPerform() {
        if (hasIntro) {
            continuesNormalAttack(2.0)
        } else if (lib1Casted) {
            continuesNormalAttack(1.3)
        }
        var duration = 1.2
        if (lib1Casted) duration = 4.4
        val start = timeNow()
        while (timeElapsedAccountingForFreeze(start) < duration) {
            cycleStart()
            if (timeElapsedAccountingForFreeze(lib2) < 10 && isConFull()) return switchNextChar()
            if (clickResonance().clicked) {
                // pass
            } else if (liberationAvailable()) {
                val isLib2 = task.findOne(Labels.denia_end_lib)
                if (clickLiberation(waitIfCdReady = 0.0)) {
                    if (isLib2 != null) {
                        lib2 = timeNow()
                        lib1Casted = false
                        clickEcho(timeOut = 0.0)
                        return switchNextChar()
                    } else {
                        lib1Casted = true
                        // for i in range(12):
                        //     self.click(after_sleep=0.1)
                        // self.task.send_key('space')
                        // for i in range(12):
                        //     self.click(after_sleep=0.1)
                        // self.click_resonance()
                        // self.click(after_sleep=0.1)
                        continuesNormalAttack(1.9)
                        return switchNextChar()
                    }
                }
            } else {
                click()
            }
            cycleSleep()
        }

        switchNextChar()
    }

    // def click_resonance(self, **kwargs):
    //     if self.task.find_one(Labels.denia_lib2):
    //         return super().click_resonance()
    //     else:
    //         return [False]
    override fun getSwitchPriority(currentChar: BaseChar?, hasIntro: Boolean, targetLowCon: Boolean): Int {
        return if (hasIntro) {
            if ((currentChar is Aemeath || currentChar?.isInstanceOfName("Qingxiao") == true) && !hasBuff()) {
                SwitchPriority.NORMAL
            } else SwitchPriority.NO + 1
        } else if (hasBuff()) {
            SwitchPriority.LOW
        } else {
            super.getSwitchPriority(currentChar, hasIntro, targetLowCon)
        }
    }
}
