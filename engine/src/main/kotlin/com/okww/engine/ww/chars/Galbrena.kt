package com.okww.engine.ww.chars

import com.okww.engine.core.Box
import com.okww.engine.ww.combat.BaseCombatTask
import com.okww.engine.ww.timeNow
import java.lang.reflect.InvocationTargetException

/** Port of src/char/Galbrena.py. */
class Galbrena(
    task: BaseCombatTask, index: Int, charName: String? = null, confidence: Double = 1.0, ringIndex: Int = -1,
    charType: CharType = CharType.MAIN_DPS, buffTime: Double? = null,
) : BaseChar(task, index, charName, confidence, ringIndex, charType, buffTime) {

    override fun doPerform() {
        if (hasIntro) {
            logger.debug("has_intro wait and heavy attack for 86F and dodge")
            task.mouseDown()
            sleep(1.0)
            if (needFastPerform()) {
                task.mouseUp()
                return switchNextChar()
            }
            sleep(0.44)
            task.mouseUp()
            continuesRightClick(0.6)
        } else if (flying()) waitDown()
        clickEcho(timeOut = 0.0)
        if (isForteFull() && !needFastPerform()) {
            clickResonance()
            if (clickLiberation()) continuesNormalAttack(1.0)
        }
        if (checkRes() != null && !needFastPerform()) {
            clickLiberation()
            val start = timeNow()
            while (checkRes() != null && timeNow() - start < 10) {
                if (flying()) shorekeeperAutoDodge()
                click(afterSleep = 0.1)
                checkCombat()
            }
            return switchNextChar()
        }
        continuesNormalAttack(1.0)
        clickResonance()
        return switchNextChar()
    }

    /** Python returns the best match (truthy Box) or False. */
    fun checkRes(): Box? {
        if (!task.inTeamAndWorld()) return null
        // PC: the skull in the "long" slot (action layout); phone: the attack button shows an action icon
        val best = actionLayoutBox()
        logger.debug("check res $best")
        return best
    }

    /**
     * Python: `isinstance(char, ShoreKeeper)` -> `char.auto_dodge(condition=self.flying)`. ShoreKeeper is ported in
     * another file set, so it is resolved by class name and its `autoDodge(condition)` is called reflectively.
     */
    fun shorekeeperAutoDodge(): Boolean? {
        for (char in task.chars) {
            if (char != null && char.isInstanceOfName("ShoreKeeper")) {
                val m = char.javaClass.methods.firstOrNull { it.name == "autoDodge" && it.parameterCount == 1 } ?: return null
                val condition: () -> Boolean = { flying() }
                try {
                    return m.invoke(char, condition) as? Boolean
                } catch (e: InvocationTargetException) {
                    throw e.targetException
                }
            }
        }
        return null
    }
}
