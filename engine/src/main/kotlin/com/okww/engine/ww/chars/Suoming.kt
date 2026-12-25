package com.okww.engine.ww.chars

import com.okww.engine.core.truthy
import com.okww.engine.ww.Labels
import com.okww.engine.ww.combat.BaseCombatTask
import com.okww.engine.ww.timeNow

/** Port of src/char/Suoming.py. */
class Suoming(
    task: BaseCombatTask,
    index: Int,
    charName: String? = null,
    confidence: Double = 1.0,
    ringIndex: Int = -1,
    charType: CharType = CharType.MAIN_DPS,
    buffTime: Double? = null,
) : BaseChar(task, index, charName, confidence, ringIndex, charType, buffTime) {
    companion object {
        const val FORTE_TIMEOUT = 15.0
        const val RESONANCE_HOLD_TIMEOUT = 6.0
        const val RESONANCE_READY_TIMEOUT = 8.0
    }

    /** Called during BaseChar's constructor (via getCharType/getBuffTime): only reads [task]. */
    fun isDpsConfig(): Boolean = truthy(task.charConfig["Suoming DPS"])

    override fun getCharType(): CharType = if (isDpsConfig()) CharType.MAIN_DPS else CharType.SUB_DPS

    override fun getBuffTime(): Double {
        if (isDpsConfig()) return getDefaultBuffTime(CharType.MAIN_DPS)
        return super.getBuffTime()
    }

    override fun doPerform() {
        // Kit reference: https://ww.nanoka.cc/character/1312/
        if (hasIntro) continuesNormalAttack(duration = 1.6)
        val liberated = clickLiberation(waitIfCdReady = 1.0)
        val dps = isDpsConfig()
        // Support passes Unison; DPS consumes it with Rift Cleaver for Seal Master.
        if (liberated && !dps) {
            clickEcho(timeOut = 0.0)
            switchNextChar(freeIntro = true)
            return
        }

        if (liberated || hasIntro) {
            if (!liberated) clickEcho(timeOut = 0.0)
            if (dps) clickResonance(sendClick = false, timeOut = 1.0)
            performForte()
        } else {
            continuesNormalAttack(1.1)
        }
        switchNextChar()
    }

    fun forteAvailable(): Boolean = task.findOne(Labels.suoming_forte_e) != null

    fun performForte() {
        continuesClickUntil({ forteAvailable() }, timeOut = FORTE_TIMEOUT)
        holdForteResonance()
    }

    fun holdForteResonance() {
        val key = getResonanceKey()
        val start = timeNow()
        var down = false
        try {
            checkCombat()
            while (timeElapsedAccountingForFreeze(start) < RESONANCE_HOLD_TIMEOUT && forteAvailable()) {
                if (down) {
                    task.sendKeyUp(key)
                    sleep(0.1)
                }
                task.sendKeyDown(key)
                down = true
                sleep(2.0)
            }
            sleep(3.0)
            task.waitUntil({ resonanceAvailable() }, timeOut = RESONANCE_READY_TIMEOUT, preAction = { checkCombat() })
        } finally {
            task.sendKeyUp(key)
        }
        clickEcho()
        sleep(0.01)
    }
}
