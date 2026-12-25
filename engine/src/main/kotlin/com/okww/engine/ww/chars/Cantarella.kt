package com.okww.engine.ww.chars

import com.okww.engine.ww.timeNow
import com.okww.engine.ww.combat.BaseCombatTask

/** Port of src/char/Cantarella.py. */
class Cantarella(
    task: BaseCombatTask, index: Int, charName: String? = null, confidence: Double = 1.0, ringIndex: Int = -1,
    charType: CharType = CharType.MAIN_DPS, buffTime: Double? = null,
) : BaseChar(task, index, charName, confidence, ringIndex, charType, buffTime) {

    var lastHeavy = -1.0

    init {
        checkFOnSwitch = true
    }

    override fun getSwitchPriority(currentChar: BaseChar?, hasIntro: Boolean, targetLowCon: Boolean): Int {
        if (hasIntro && currentChar != null && currentChar.charName in setOf("char_roccia", "char_sanhua")) {
            return SwitchPriority.MUST
        }
        return super.getSwitchPriority(currentChar, hasIntro, targetLowCon)
    }

    override fun doPerform() {
        var performUnderOutro = false
        if (hasIntro) {
            continuesNormalAttack(1.2)
            if (hasSubDpsIntro && checkOutro() in setOf("char_roccia", "char_sanhua")) performUnderOutro = true
        }
        clickLiberation()
        if (isMouseForteFull() || !isForteFull()) {
            clickResonance()
            if (performUnderOutro && flying()) waitDown()
            if (!flying() && isMouseForteFull()) {
                if (heavyClickForte { isMouseForteFull() } == true) lastHeavy = timeNow()
            } else if (clickEcho()) {
                return switchNextChar()
            } else {
                continuesNormalAttack(0.1)
                return switchNextChar()
            }
        }
        var forteDelay = timeNow()
        var count = -0.1
        while (timeElapsedAccountingForFreeze(lastHeavy) < 8 && !isMouseForteFull()) {
            val now = timeNow()
            // Python: `self.resonance_available() and self.click_resonance(send_click=False)`; the returned tuple is
            // always truthy, so only resonance_available() decides.
            if (resonanceAvailable() && clickResonance(sendClick = false).let { true }) {
                if (!performUnderOutro) {
                    task.mouseUp()
                    return switchNextChar()
                }
            }
            if (!performUnderOutro && needFastPerform() && timeElapsedAccountingForFreeze(lastPerform) > 1.1) break
            if (now - forteDelay > count) {
                task.mouseUp()
                sleep(0.2)
                task.mouseDown()
                count += 1
            }
            if (isForteFull()) {
                forteDelay = now
            } else if (now - forteDelay > 0.5) {
                break
            }
            checkCombat()
            task.nextFrame()
        }
        task.mouseUp()
        clickEcho()
        switchNextChar()
    }

    override fun resonanceAvailable(): Boolean {
        if (!isMouseForteFull() && isForteFull()) return !hasCd("resonance")
        return super.resonanceAvailable()
    }

    override fun onCombatEnd(chars: List<BaseChar?>) {
        val nextChar = ((index + 1) % chars.size + 1).toString()
        logger.debug("Cantarella on_combat_end $index switch next char: $nextChar")
        task.sendKey(nextChar)
    }

    override fun isForteFull(): Boolean {
        val box = task.boxOfScreenScaled(5120, 2880, 3034, 2640, 3090, 2700, name = "forte_full", hcenter = true)
        val whitePercent = task.calculateColorPercentage(forteWhiteColor, box)
        logger.debug("forte_color_percent $whitePercent")
        return whitePercent > 0.06
    }
}
