package com.okww.engine.ww.chars

import com.okww.engine.core.truthy
import com.okww.engine.ww.timeNow
import com.okww.engine.ww.combat.BaseCombatTask

/**
 * Port of src/char/Chisa.py. [getCharType]/[getBuffTime] run from BaseChar's constructor; they only read the
 * constructor parameter [task] (like Python's `self.task`), never subclass fields.
 */
class Chisa(
    task: BaseCombatTask, index: Int, charName: String? = null, confidence: Double = 1.0, ringIndex: Int = -1,
    charType: CharType = CharType.MAIN_DPS, buffTime: Double? = null,
) : BaseChar(task, index, charName, confidence, ringIndex, charType, buffTime) {
    companion object {
        const val SUPPORT_ACTION_DURATION = 1.2
        const val SUPPORT_LONG_ACTION_DURATION = 10.0
        const val INTRO_NORMAL_ATTACK_DURATION = 2.0
    }

    fun isDpsConfig(): Boolean = truthy(task.charConfig["Chisa DPS"])

    override fun getCharType(): CharType {
        if (isDpsConfig()) return CharType.MAIN_DPS
        return super.getCharType()
    }

    override fun getBuffTime(): Double {
        if (isDpsConfig()) return getDefaultBuffTime(CharType.MAIN_DPS)
        return super.getBuffTime()
    }

    override fun doPerform() {
        if (isDpsConfig()) return doDpsPerform()
        return doSupportPerform()
    }

    fun doSupportPerform() {
        val needsLongActions = hasIntro && !hasBuff()
        if (hasIntro) continuesNormalAttack(INTRO_NORMAL_ATTACK_DURATION)

        val duration = if (needsLongActions) SUPPORT_LONG_ACTION_DURATION else SUPPORT_ACTION_DURATION
        if (flying() && !liberationAvailable() && !resonanceAvailable()) waitDown()
        clickEcho(timeOut = 0.0)

        val start = timeNow()
        while (timeElapsedAccountingForFreeze(start) < duration) {
            cycleStart()
            if (isConFull()) return switchNextChar()
            if (liberationAvailable()) {
                clickLiberation(waitIfCdReady = 0.0)
            } else if (isForteFull()) {
                if (performForte()) break
            } else if (clickResonance(timeOut = 0.0).clicked) {
                // pass
            } else {
                click()
            }
            cycleSleep()
        }

        return switchNextChar()
    }

    fun doDpsPerform() {
        var timeout = 2.5
        checkFOnSwitch = true
        if (hasIntro) {
            continuesNormalAttack(0.8)
            timeout = 2.3
        }
        if (flying() && !liberationAvailable() && !resonanceAvailable()) waitDown()
        clickEcho()
        var start = timeNow()
        var underLiber = false
        while (timeNow() - start < timeout) {
            if (timeNow() - start < 0.5 && clickLiberation()) {
                start = timeNow()
                underLiber = true
                timeout = 10.0
                sleep(0.2)
            }
            if (timeNow() - start < 0.5 && !isForteFull() && clickResonance().clicked) {
                start = timeNow()
                if (timeout != 10.0) timeout = 1.7
            }
            if ((underLiber || isDpsConfig()) && isForteFull() && performForte()) {
                checkFOnSwitch = false
                return switchNextChar()
            }
            click()
            checkCombat()
            task.nextFrame()
        }
        switchNextChar()
    }

    fun performForte(): Boolean {
        if (flying()) waitDown()
        task.sendKey(getResonanceKey(), downTime = 1.2)
        if (isForteFull()) return false
        heavyAttack(3.5)
        return true
    }
}
