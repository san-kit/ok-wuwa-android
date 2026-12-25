package com.okww.engine.ww.chars

import com.okww.engine.ww.timeNow
import com.okww.engine.ww.combat.BaseCombatTask

/** Port of src/char/Brant.py. */
class Brant(
    task: BaseCombatTask, index: Int, charName: String? = null, confidence: Double = 1.0, ringIndex: Int = -1,
    charType: CharType = CharType.MAIN_DPS, buffTime: Double? = null,
) : BaseChar(task, index, charName, confidence, ringIndex, charType, buffTime) {

    var performAnchor = 0.0
    var attribute = 0
    /** Python char_lupa (a Lupa instance; Lupa is ported in another module). */
    var charLupa: BaseChar? = null
    /** Python sets self.in_liberaction dynamically in do_perform (never read). */
    var inLiberaction = 0

    init {
        checkFOnSwitch = false
    }

    override fun resetState() {
        super.resetState()
        attribute = 0
        charLupa = null
    }

    override fun doPerform() {
        decideTeammate()
        if (hasIntro) {
            continuesNormalAttack(1.3)
            if (hasSubDpsIntro && checkOutro() in setOf("char_lupa") && performInOutro()) return switchNextChar()
        }
        fBreak()
        if (isForteFull() && resonanceAvailable()) {
            resonanceForteFull()
            lastLiberation = -1.0
            performAnchor = timeNow()
            if (echoAvailable()) clickEcho()
        }
        if (!needFastPerform() && !isForteFull() && clickLiberation()) continuesNormalAttack(0.8)
        clickJumpWithClick(1.3)
        if (isForteFull() && resonanceAvailable()) {
            resonanceForteFull()
            performAnchor = timeNow()
            inLiberaction = 0
            return switchNextChar()
        }
        if (!stillInLiberation() && echoAvailable()) clickEcho()
        switchNextChar()
    }

    fun stillInLiberation(): Boolean = timeElapsedAccountingForFreeze(lastLiberation) < 12

    fun performInOutro(): Boolean {
        var clickFlag = 0
        var start = timeNow()
        var timeout = 1.5
        var liber = false
        if (stillInLiberation()) {
            timeout = 10.0
            liber = true
        }
        while (true) {
            if (isForteFull() && resonanceAvailable()) {
                logger.debug("perform anchar")
                resonanceForteFull()
                lastLiberation = -1.0
                waitDown(4.0)
                if (liber) break // Python: `break` followed by an unreachable `return True`
            }
            if (liberationAvailable() && clickLiberation()) {
                start = timeNow()
                timeout = 10.0
                liber = true
            }
            if (timeNow() - start > timeout) break
            if (task.hasLavitator && !flying()) {
                flickResonance()
                sleep(0.2)
            } else if (!task.hasLavitator) {
                task.jump()
            }
            click()
            clickFlag = 1 - clickFlag
            checkCombat()
            task.nextFrame()
        }
        clickEcho()
        return true
    }

    fun resonanceForteFull() {
        val start = timeNow()
        while (resonanceAvailable() && isForteFull()) {
            sendResonanceKey()
            if (timeNow() - start > 1) break
            checkCombat()
            task.nextFrame()
        }
    }

    fun clickJumpWithClick(delay: Double = 0.1) {
        var clickFlag = 0
        if (task.hasLavitator && !flying()) {
            flickResonance()
            sleep(0.2)
            clickFlag = 1
        }
        val start = timeNow()
        while (true) {
            if (timeNow() - start > delay) break
            if (clickFlag == 0) task.jump() else click()
            clickFlag = 1 - clickFlag
            task.nextFrame()
        }
    }

    override fun getSwitchPriority(currentChar: BaseChar?, hasIntro: Boolean, targetLowCon: Boolean): Int {
        decideTeammate()
        if (timeElapsedAccountingForFreeze(performAnchor, true) < 4) return SwitchPriority.NO
        if (stillInLiberation()) return SwitchPriority.MUST
        if (hasIntro && currentChar != null && currentChar.charName in setOf("char_lupa")) return SwitchPriority.MUST
        return super.getSwitchPriority(currentChar, hasIntro, targetLowCon)
    }

    fun decideTeammate() {
        if (attribute > 0) return
        for (char in task.chars) {
            logger.debug("teammate char: ${char?.charName}")
            if (char != null && char.isInstanceOfName("Lupa")) {
                charLupa = char
                attribute = 1
                return
            }
        }
        attribute = 1
        return
    }

    fun flickResonance(timeOut: Double = 0.2, sendClick: Boolean = true): Boolean {
        if (sendClick && resonanceAvailable()) {
            task.waitUntil({ currentResonance() > 0 }, postAction = { clickWithInterval() }, timeOut = 0.2)
        }
        if (currentResonance() > 0 && resonanceAvailable()) {
            task.waitUntil({ !resonanceAvailable() }, postAction = { sendResonanceKey() }, timeOut = timeOut)
            return true
        }
        return false
    }

    /** Python overrides wait_down(time_out=1.2, click=True); BaseChar callers get the 1.2 s default. */
    override fun waitDown(click: Boolean) = waitDown(1.2, click)

    fun waitDown(timeOut: Double, click: Boolean = true) {
        task.waitUntil({ !flying() }, postAction = if (click) ({ clickWithInterval() }) else null, timeOut = timeOut)
    }
}
