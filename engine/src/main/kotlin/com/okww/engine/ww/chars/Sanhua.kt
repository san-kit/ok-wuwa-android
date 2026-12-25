package com.okww.engine.ww.chars

import com.okww.engine.ww.combat.BaseCombatTask
import com.okww.engine.ww.timeNow

/** Port of src/char/Sanhua.py. */
class Sanhua(
    task: BaseCombatTask,
    index: Int,
    charName: String? = null,
    confidence: Double = 1.0,
    ringIndex: Int = -1,
    charType: CharType = CharType.MAIN_DPS,
    buffTime: Double? = null,
) : BaseChar(task, index, charName, confidence, ringIndex, charType, buffTime) {

    override fun doPerform() {
        var liberClicked = false
        var sleepTime = 0.85
        sleep(0.02)
        var start = timeNow()
        task.mouseDown()
        waitDown(click = false)
        if (clickLiberation(sendClick = false)) {
            liberClicked = true
            sleepTime += 0.1
            sleep(0.15, false)
        } else if (resonanceAvailable()) {
            task.mouseUp()
            clickResonance(sendClick = false)
            start = timeNow()
            task.mouseDown()
            sleep(0.1, false)
        }
        sleepTime -= timeElapsedAccountingForFreeze(start)
        logger.info("Sanhua to_sleep $sleepTime")
        if (sleepTime > 0) sleep(sleepTime, false)
        task.mouseUp()
        sleep(0.8)
        if (liberClicked) {
            clickResonance(sendClick = false)
            sleep(0.3)
        }
        if (isConFull()) clickEcho()
        switchNextChar()
    }
}
