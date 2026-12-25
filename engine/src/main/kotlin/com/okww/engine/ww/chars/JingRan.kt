package com.okww.engine.ww.chars

import com.okww.engine.ww.combat.BaseCombatTask
import com.okww.engine.ww.timeNow

/** Port of src/char/JingRan.py. */
class JingRan(
    task: BaseCombatTask, index: Int, charName: String? = null, confidence: Double = 1.0, ringIndex: Int = -1,
    charType: CharType = CharType.MAIN_DPS, buffTime: Double? = null,
) : BaseChar(task, index, charName, confidence, ringIndex, charType, buffTime) {
    companion object {
        const val BUILD_TIMEOUT = 8.0
        const val YINGHUO_DURATION = 15.0
    }

    override fun doPerform() {
        // Kit reference: https://ww.nanoka.cc/character/1212/
        waitIntro()
        clickEcho(timeOut = 0.0)

        val start = timeNow()
        var liberationStart: Double? = null
        while (timeElapsedAccountingForFreeze(start) < BUILD_TIMEOUT + YINGHUO_DURATION) {
            if (liberationStart == null) {
                if (timeElapsedAccountingForFreeze(start) >= BUILD_TIMEOUT) break
            } else if (timeElapsedAccountingForFreeze(liberationStart) >= YINGHUO_DURATION) break

            cycleStart()
            // Spend 300 Qi before liberation adds 200; each heavy also changes stance.
            if (isForteFull()) {
                heavyClickForte()
            } else if (liberationStart == null && clickLiberation(waitIfCdReady = 0.0)) {
                liberationStart = timeNow()
            } else if (clickResonance(sendClick = false, timeOut = 1.0).clicked) {
                // Normal attack chains the airborne skill follow-up, restoring 100 Qi.
                continuesNormalAttack(0.8)
            } else click(interval = 0.1)
            cycleSleep()
        }
        switchNextChar()
    }
}
