package com.okww.engine.ww.chars

import com.okww.engine.core.ColorRange
import com.okww.engine.ww.combat.BaseCombatTask
import com.okww.engine.ww.timeNow

/** Xigelika.py module-level forte_white_color (same values as BaseChar's). 用于检测共鸣回路UI元素可用状态的白色颜色范围。 */
private val xigelikaForteWhiteColor = ColorRange.rgb(244, 255, 246, 255, 250, 255)

/** Port of src/char/Xigelika.py (Sigrika). */
class Xigelika(
    task: BaseCombatTask,
    index: Int,
    charName: String? = null,
    confidence: Double = 1.0,
    ringIndex: Int = -1,
    charType: CharType = CharType.MAIN_DPS,
    buffTime: Double? = null,
) : BaseChar(task, index, charName, confidence, ringIndex, charType, buffTime) {

    override fun doPerform() {
        if (hasIntro) continuesNormalAttack(0.77) else waitDown()
        performEverything()
        switchNextChar()
    }

    /** Python returns True or None. */
    fun lib(): Boolean {
        if (clickLiberation(waitIfCdReady = 0.0)) {
            fBreak()
            return true
        }
        return false
    }

    fun performEverything() {
        var start = timeNow()
        var timeOut = 0.5
        if (hasSubDpsIntro) timeOut = 15.0
        while (timeElapsedAccountingForFreeze(start) < timeOut) {
            clickEcho(timeOut = 0.0)
            if (flying()) shorekeeperAutoDodge()
            if (handleHeavy()) {
                return
            } else if (!hasIntro && lib()) {
                timeOut = 15.0
                start = timeNow()
            } else if (clickResonance(sendClick = false, timeOut = 2.0).clicked) {
                // pass
            } else {
                click(interval = 0.1)
            }
            sleep(0.05)
        }
    }

    fun heavyWaitHighlightDown(): Any? {
        val useMouse = hasLongAction()
        val wait: () -> Boolean
        if (useMouse) {
            task.mouseDown()
            wait = { !hasLongAction() }
        } else {
            if (hasCd("resonance")) {
                click(interval = 0.1)
                sleep(0.05)
                return false
            }
            task.sendKeyDown(getResonanceKey())
            wait = { !isForteFull() }
        }
        val ret = task.waitUntil(wait, timeOut = 1.2)
        if (useMouse) task.mouseUp() else task.sendKeyUp(getResonanceKey())
        sleep(0.01)
        return ret
    }

    fun handleHeavy(): Boolean {
        var handled = false
        val start = timeNow()
        while (isForteFull() && timeElapsedAccountingForFreeze(start) < 3) {
            heavyWaitHighlightDown()
            handled = true
        }
        return handled
    }

    fun shorekeeperAutoDodge(): Boolean? = shorekeeperAutoDodgeFor()

    override fun isForteFull(): Boolean {
        val box = task.boxOfScreenScaled(5120, 2880, 3032, 2654, 3076, 2700, name = "forte_full", hcenter = true)
        val whitePercent = task.calculateColorPercentage(xigelikaForteWhiteColor, box)
        box.confidence = whitePercent
        logger.debug("sigrika find forte $whitePercent")
        task.drawBoxes("forte_full", box)
        return whitePercent > 0.1
    }
}
