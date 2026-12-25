package com.okww.engine.ww.chars

import com.okww.engine.core.truthy
import com.okww.engine.ww.combat.BaseCombatTask
import com.okww.engine.ww.timeNow

/** Port of src/char/ShoreKeeper.py. */
class ShoreKeeper(
    task: BaseCombatTask,
    index: Int,
    charName: String? = null,
    confidence: Double = 1.0,
    ringIndex: Int = -1,
    charType: CharType = CharType.MAIN_DPS,
    buffTime: Double? = null,
) : BaseChar(task, index, charName, confidence, ringIndex, charType, buffTime) {
    var outrotime = -1.0
    var dodgeCount = 0
    var attribute = 0

    init {
        checkFOnSwitch = true
    }

    override fun getSwitchPriority(currentChar: BaseChar?, hasIntro: Boolean, targetLowCon: Boolean): Int {
        decideTeammate()
        val currentName = currentChar?.charName
        if (attribute == 2 && hasIntro && currentName in setOf("Augusta", "char_augusta")) return SwitchPriority.MUST
        return super.getSwitchPriority(currentChar, hasIntro, targetLowCon)
    }

    override fun skipCombatCheck(): Boolean = hasIntro || flying()

    fun decideTeammate() {
        if (attribute > 0) return
        // Augusta is ported in another file set: isinstance by class name.
        attribute = if (task.hasChar("Augusta") != null) 2 else 1
    }

    override fun doPerform() {
        if (hasIntro) {
            task.skipCombatCheck = true
            try {
                logger.debug("ShoreKeeper wait intro animation")
                Thread.sleep(100) // Python time.sleep(0.1)
                if (!task.inTeamAndWorld()) {
                    task.waitInTeamAndWorld(timeOut = 4.0, raiseIfNotFound = false)
                } else {
                    continuesNormalAttack(1.2)
                }
            } finally {
                task.skipCombatCheck = false
            }
        }
        clickEcho(timeOut = 0.0)
        clickLiberation()
        // Python `if not self.click_resonance():` tests the returned tuple, which is always truthy, so the heavy
        // attack below is never reached; kept as is.
        if (!truthy(clickResonance())) heavyClickForte { isMouseForteFull() }
        switchNextChar()
    }

    override fun switchNextChar(postAction: ((BaseChar, Boolean) -> Unit)?, freeIntro: Boolean, targetLowCon: Boolean) {
        if (isConFull()) {
            outrotime = timeNow()
            dodgeCount = 5
        }
        super.switchNextChar(postAction, freeIntro, targetLowCon)
    }

    fun autoDodge(condition: () -> Boolean): Boolean {
        var clicked = false
        if (timeElapsedAccountingForFreeze(outrotime) < 30 && dodgeCount > 0) {
            val start = timeNow()
            while (timeNow() - start < 1.5) {
                if (!condition()) break
                continuesRightClick(0.05)
                sleep(0.05)
                clicked = true
                task.nextFrame()
            }
        }
        if (clicked) {
            dodgeCount -= 1
            logger.info("ShoreKeepers auto dodge success!")
        }
        return clicked
    }
}
