package com.okww.engine.ww.chars

import com.okww.engine.core.truthy
import com.okww.engine.ww.combat.BaseCombatTask
import com.okww.engine.ww.timeNow

/** Port of src/char/Lingyang.py: Glacio main DPS placeholder with a bounded Striding Lion style loop. */
class Lingyang(
    task: BaseCombatTask, index: Int, charName: String? = null, confidence: Double = 1.0, ringIndex: Int = -1,
    charType: CharType = CharType.MAIN_DPS, buffTime: Double? = null,
) : BaseChar(task, index, charName, confidence, ringIndex, charType, buffTime) {
    companion object {
        const val FIELD_TIME_OUT = 8.0
        const val INTRO_ATTACK_TIME = 0.8
        const val POST_LIB_ATTACK_TIME = 1.0
    }

    override fun doPerform() {
        if (hasIntro) continuesNormalAttack(INTRO_ATTACK_TIME)
        waitDown()

        clickEcho(timeOut = 0.0)
        if (liberationAvailable()) {
            if (clickLiberation(sendClick = true)) continuesNormalAttack(POST_LIB_ATTACK_TIME)
        }

        performLionCycle()
        switchNextChar()
    }

    fun performLionCycle() {
        val start = timeNow()
        while (timeElapsedAccountingForFreeze(start) < FIELD_TIME_OUT) {
            if (isConFull() && timeElapsedAccountingForFreeze(start) > 2) break
            if (isMouseForteFull()) {
                if (truthy(heavyClickForte { isMouseForteFull() })) continuesNormalAttack(0.4)
                continue
            }
            if (resonanceAvailable()) {
                if (clickResonance(sendClick = true, timeOut = 1.0).clicked) {
                    continuesNormalAttack(0.35)
                    continue
                }
            }
            if (liberationAvailable()) {
                clickLiberation(sendClick = true, waitIfCdReady = 0.0)
                continue
            }
            click(interval = 0.1)
            sleep(0.05)
        }
    }
}
