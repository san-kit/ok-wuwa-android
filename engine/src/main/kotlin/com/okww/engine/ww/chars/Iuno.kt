package com.okww.engine.ww.chars

import com.okww.engine.core.truthy
import com.okww.engine.ww.combat.BaseCombatTask
import com.okww.engine.ww.timeNow

/**
 * Port of src/char/Iuno.py.
 *
 * Init order: [getCharType]/[getBuffTime] run from BaseChar's constructor; they only read `task` (a BaseChar
 * constructor property, assigned before any initializer) and the global character config.
 */
class Iuno(
    task: BaseCombatTask, index: Int, charName: String? = null, confidence: Double = 1.0, ringIndex: Int = -1,
    charType: CharType = CharType.MAIN_DPS, buffTime: Double? = null,
) : BaseChar(task, index, charName, confidence, ringIndex, charType, buffTime) {
    var lastHeavy = 0.0

    fun isC6(): Boolean = truthy(task.charConfig["Iuno C6"])

    override fun getCharType(): CharType {
        if (isC6()) return CharType.MAIN_DPS
        return super.getCharType()
    }

    override fun getBuffTime(): Double {
        if (isC6()) return getDefaultBuffTime(CharType.MAIN_DPS)
        return super.getBuffTime()
    }

    override fun doPerform() {
        waitDown()
        doEverything()
        switchNextChar()
    }

    /** Python returns True after the special heavy, else None. */
    fun doEverything(timeOut0: Double = 1.5): Boolean? {
        var timeOut = timeOut0
        if (hasIntro) timeOut += 4
        var start = timeNow()
        var lastAction = "click"
        clickEcho()
        var c6Performed = false
        var jumped = false
        while (timeElapsedAccountingForFreeze(start) < timeOut) {
            val cycleStart = timeNow()
            var heavySuccess = false
            while (timeElapsedAccountingForFreeze(lastHeavy) > 20 &&
                task.findFeature("iuno_heavy", box = "box_extra_action", threshold = 0.6).isNotEmpty()
            ) {
                // 特殊重击可用
                sleep(0.05)
                heavyAttack()
                sleep(0.05)
                heavySuccess = true
            }
            if (heavySuccess) {
                lastHeavy = timeNow()
                if (!c6Performed && isC6()) {
                    c6Performed = true
                    start = timeNow()
                    timeOut = 5.0
                    // 6命多打一轮
                    logger.debug("iuno c6 continue")
                } else return true
            }
            if (!jumped && task.findFeature("iuno_jump", box = "box_extra_action", threshold = 0.6).isNotEmpty()) {
                // 可以跳 起跳
                while (task.findFeature("iuno_jump", box = "box_extra_action", threshold = 0.6).isNotEmpty()) {
                    task.jump(afterSleep = 0.1)
                }
                timeOut += 3
                jumped = true
                if (hasIntro) continue
                else return null // 没有intro, 切人取消后摇
            }
            if (timeElapsedAccountingForFreeze(lastLiberation) > 20 && clickLiberation(waitIfCdReady = 0.0)) {
                // 开大招
                start = timeNow()
                timeOut = 3.0
            }
            if (lastAction == "click") { // 左键和e轮流点击
                lastAction = "resonance"
                sendResonanceKey()
            } else {
                lastAction = "click"
                click()
            }
            sleep(0.1 - (timeNow() - cycleStart))
        }
        return null
    }

    override fun onCombatEnd(chars: List<BaseChar?>) {
        switchOtherChar()
    }
}
