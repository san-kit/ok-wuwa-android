package com.okww.engine.ww.chars

import com.okww.engine.ww.combat.BaseCombatTask
import com.okww.engine.ww.timeNow

/** Port of src/char/Phrolova.py. */
class Phrolova(
    task: BaseCombatTask,
    index: Int,
    charName: String? = null,
    confidence: Double = 1.0,
    ringIndex: Int = -1,
    charType: CharType = CharType.MAIN_DPS,
    buffTime: Double? = null,
) : BaseChar(task, index, charName, confidence, ringIndex, charType, buffTime) {
    var sp = false
    var resReady = false

    init {
        lastLiberation = -1.0
    }

    override fun skipCombatCheck(): Boolean = timeElapsedAccountingForFreeze(lastLiberation) < 2

    override fun fBreak(checkFOnSwitch: Boolean, force: Boolean): Boolean {
        if (checkFOnSwitch && !force && lastLiberation >= 0 &&
            timeElapsedAccountingForFreeze(lastLiberation) < 24
        ) {
            val (inTeam, currentIndex, _) = task.inTeam()
            // Hecate cannot execute; keep the post-switch attempt for the teammate.
            if (inTeam && currentIndex == index) return false
        }
        return super.fBreak(checkFOnSwitch = checkFOnSwitch, force = force)
    }

    override fun doPerform() {
        lastLiberation = -1.0
        var performUnderOutro = false
        sp = false
        if (hasIntro) {
            resReady = false
            if (checkOutro() in setOf("char_cantarella")) performUnderOutro = true
            continuesNormalAttack(1.7)
            continuesRightClick(0.1)
        }
        if (flying()) waitDown()
        if (liberationAvailable() && clickLiberation(waitIfCdReady = 0.0)) {
            switchNextChar()
            return
        }
        if (heavyAndLiber()) {
            switchNextChar()
            return
        }
        if (resonanceAvailable() || resReady) {
            continuesNormalAttack(0.1)
            clickResonance()
            continuesNormalAttack(0.1)
            task.waitUntil({ !resonanceAvailable() }, postAction = { task.click() }, timeOut = 0.3)
            if (!clickEcho()) continuesRightClick(0.1)
        }
        resReady = false
        val start = timeNow()
        var timeout: () -> Boolean = { timeNow() - start < 4 }
        if (performUnderOutro) {
            timeout = { timeElapsedAccountingForFreeze(lastPerform) < 16 }
            sp = true
        }
        while (timeout()) {
            if (liberationAvailable() && clickLiberation(waitIfCdReady = 0.0)) {
                switchNextChar()
                return
            }
            if (flying()) shorekeeperAutoDodge()
            if (heavyAndLiber()) {
                switchNextChar()
                return
            }
            if (resonanceAvailable() && 1 < timeNow() - start) {
                if (performUnderOutro) {
                    continuesNormalAttack(0.3)
                    if (clickResonance().clicked) {
                        continuesNormalAttack(0.1)
                        task.waitUntil({ !resonanceAvailable() }, postAction = { task.click() }, timeOut = 0.3)
                        if (!clickEcho()) continuesRightClick(0.1)
                    }
                } else {
                    resReady = true
                    break
                }
            }
            task.click()
            checkCombat()
            task.nextFrame()
        }
        switchNextChar()
    }

    private fun _cantarellaOutroReady(currentChar: BaseChar?, hasIntro: Boolean): Boolean =
        timeElapsedAccountingForFreeze(lastLiberation) > 14 && hasIntro && currentChar != null &&
            currentChar.charName in setOf("char_cantarella")

    override fun getSwitchPriority(currentChar: BaseChar?, hasIntro: Boolean, targetLowCon: Boolean): Int {
        logger.debug("Phrolova last_liberation ${timeElapsedAccountingForFreeze(lastLiberation)}")
        if (_cantarellaOutroReady(currentChar, hasIntro)) return SwitchPriority.MUST
        if (timeElapsedAccountingForFreeze(lastLiberation) < 24) return SwitchPriority.NO
        return super.getSwitchPriority(currentChar, hasIntro, targetLowCon)
    }

    override fun resonanceAvailable(): Boolean {
        if (sp) return !(flying() || hasCd("resonance"))
        return super.resonanceAvailable()
    }

    /** Python returns True or None. */
    fun heavyAndLiber(): Boolean {
        if (heavyClickForte { isMouseForteFull() } == true) {
            logger.debug("Phrolova heavy_click_forte")
            task.waitUntil({ clickLiberation(waitIfCdReady = 0.0) }, timeOut = 3.0)
            return true
        }
        return false
    }

    fun shorekeeperAutoDodge(): Boolean? = shorekeeperAutoDodgeFor()
}
