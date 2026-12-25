package com.okww.engine.ww.chars

import com.okww.engine.core.truthy
import com.okww.engine.ww.timeNow
import com.okww.engine.ww.combat.BaseCombatTask

/** Port of src/char/Aemeath.py. */
class Aemeath(
    task: BaseCombatTask, index: Int, charName: String? = null, confidence: Double = 1.0, ringIndex: Int = -1,
    charType: CharType = CharType.MAIN_DPS, buffTime: Double? = null,
) : BaseChar(task, index, charName, confidence, ringIndex, charType, buffTime) {
    companion object {
        const val LIBERATION_COOLDOWN = 25
        const val LIBERATION_FORCE_DURATION = 30
        const val LIB2_PREPARE_WINDOW = 8
        const val INTRO_LIBERATION_DELAY = 14
    }

    var enhanceECastThisTurn = false
    var lib2CastThisTurn = false
    var mustCastLib2ThisTurn = false

    fun lib2Available(): Boolean = task.findOne("aemeath_lib2", threshold = 0.7) != null

    fun waitsForIntro(): Boolean {
        val teammates = task.chars.filter { it != null && it !== this }.map { it!! }
        // 双人队只有治疗队友时无法集齐两份增益，由爱弥斯直接站场输出。
        if (teammates.size == 1 && teammates[0].isHealer) return false
        // 三人队有副C时只在变奏入场输出，两个队友都不是副C时由爱弥斯站场输出。
        return teammates.size != 2 || teammates.any { it.isSubDps }
    }

    override fun doPerform() {
        enhanceECastThisTurn = false
        lib2CastThisTurn = false
        mustCastLib2ThisTurn = hasAllBuff() && hasIntro
        if (!mustCastLib2ThisTurn && waitsForIntro()) {
            while (hasLongAction()) {
                if (handleHeavy()) sleep(0.3)
            }
            return switchNextChar()
        } else if (hasIntro) {
            continuesNormalAttack(2.1)
        }

        performEverything()

        switchNextChar()
    }

    fun lib(): Boolean {
        val isLib2 = lib2Available()
        val liberated = clickLiberation(waitIfCdReady = 0.0)
        if (liberated) {
            if (isLib2) lib2CastThisTurn = true
        }
        return liberated
    }

    fun recordEnhanceE() {
        enhanceECastThisTurn = true
    }

    fun requiredActionPending(): Boolean =
        (hasIntro && !enhanceECastThisTurn) || (mustCastLib2ThisTurn && !lib2CastThisTurn)

    fun continueAfterAction(start: Double): Double? {
        if (hasLongAction()) return timeNow()
        if (requiredActionPending()) return start
        return null
    }

    fun performEverything() {
        var start = timeNow()
        while (timeElapsedAccountingForFreeze(start) < 12) {
            cycleStart()
            if (handleHeavy()) {
                start = timeNow()
                if (!fBreak()) sleep(0.1)
                checkCombat()
                continue
            }
            val actionPerformed: Boolean
            if (lib()) {
                if (lib2CastThisTurn) return
                actionPerformed = true
            } else if (enhanceEAvailable()) {
                if (clickResonance(hasAnimation = true, sendClick = true, animationMinDuration = 0.5, timeOut = 1.5).clicked) {
                    recordEnhanceE()
                    clickEcho(timeOut = 0.0)
                    task.nextFrame()
                }
                lib()
                if (lib2CastThisTurn) return
                actionPerformed = true
            } else {
                click()
                actionPerformed = false
            }
            if (actionPerformed) {
                start = continueAfterAction(start) ?: return
            }
            cycleSleep()
        }
    }

    fun enhanceEAvailable(): Boolean =
        task.findOne("aemeath_e1", threshold = 0.7) != null || task.findOne("aemeath_e2", threshold = 0.7) != null

    fun heavyWaitHighlightDown(): Boolean {
        task.mouseDown()
        val ret = truthy(task.waitUntil({ !hasLongAction() }, timeOut = 1.2))
        task.mouseUp()
        sleep(0.01)
        return ret
    }

    fun handleHeavy(): Boolean {
        if (!hasLongAction()) return false
        if (heavyWaitHighlightDown()) return true
        return false
    }

    override fun onCombatEnd(chars: List<BaseChar?>) {
        switchOtherChar()
    }
}
